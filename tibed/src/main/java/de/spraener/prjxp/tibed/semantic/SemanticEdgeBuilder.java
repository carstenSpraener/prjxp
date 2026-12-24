package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.SourceMimes;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.lucene.VectorChunk;
import de.spraener.prjxp.tibed.progress.ProgressListener;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

@Log
@Component
@RequiredArgsConstructor
public class SemanticEdgeBuilder {

    private final LanguagePackRegistry registry;

    /** Start and cap of the kNN window used to see past same-document parts. */
    private static final int MIN_NEIGHBOUR_WINDOW = 20;
    private static final int MAX_NEIGHBOUR_WINDOW = 1_000;

    public List<VectorChunk> selectInputChunks(List<VectorChunk> chunks) {
        return chunks.stream().filter(this::isSemanticNode).toList();
    }

    /** True when the chunk is a node of the semantic graph (its pack claims the frame level). */
    public boolean isSemanticNode(VectorChunk chunk) {
        String mime = chunk.metadata() == null ? null : chunk.metadata().get(PxChunk.PXCHUNK_MIME_TYPE);
        if (mime == null || mime.isBlank()) {
            return false;
        }
        List<LanguagePack> packs = registry.packsForMime(mime);
        if (!packs.isEmpty()) {
            // Ask every pack for this MIME: a language can be split into a chunker half
            // and a retriever half (Java), and only one of them carries the answer.
            return packs.stream().anyMatch(p -> p.isSemanticGraphNode(mime, chunk.metadata()));
        }
        // No pack claims this MIME (Markdown/PDF/plaintext are chunked without a pack).
        return SourceMimes.DOC_MIMES.contains(mime);
    }

    /** True when the chunk's MIME is a prose/document type (not code). */
    public boolean isDocMime(VectorChunk chunk) {
        String mime = chunk.metadata() == null ? null : chunk.metadata().get(PxChunk.PXCHUNK_MIME_TYPE);
        return mime != null && SourceMimes.DOC_MIMES.contains(mime);
    }

    public List<SemanticEdge> buildSemanticEdges(
            LuceneEmbeddingStore store, String project, List<VectorChunk> input, EdgeConfig config)
            throws IOException {
        return buildSemanticEdges(store, project, input, config, ProgressListener.NOOP);
    }

    /**
     * Legacy entry point for an already materialized input: builds the dense node table from the
     * list and delegates to {@link #buildEdgeSet}. Kept for callers and tests that hand in
     * their own chunks.
     */
    public List<SemanticEdge> buildSemanticEdges(
            LuceneEmbeddingStore store, String project, List<VectorChunk> input, EdgeConfig config,
            ProgressListener listener)
            throws IOException {
        SemanticNodes.Builder builder = SemanticNodes.builder();
        for (VectorChunk chunk : input) {
            builder.add(chunk.nodeId(), chunk.id(), isDocMime(chunk));
        }
        SemanticNodes nodes = builder.build();
        EdgeSet edges = buildEdgeSet(store, project, nodes, new boolean[nodes.size()], config, listener);
        List<SemanticEdge> result = new ArrayList<>(edges.size());
        for (int edge = 0; edge < edges.size(); edge++) {
            String first = nodes.nodeId(edges.source(edge));
            String second = nodes.nodeId(edges.target(edge));
            // The id-based API always reported the lexicographically smaller endpoint first.
            result.add(first.compareTo(second) <= 0
                    ? new SemanticEdge(first, second, edges.strength(edge))
                    : new SemanticEdge(second, first, edges.strength(edge)));
        }
        return result;
    }

    /**
     * One kNN search per graph node, streaming the vectors batch by batch, then the edge set as
     * primitive arrays. Only the top-k lists ({@code int[nodeCount][k]}) stay in memory.
     *
     * @param excluded nodes that must not take part (boilerplate); they are skipped as query and
     *                 as neighbour, exactly like the old "input node set" filter
     */
    public EdgeSet buildEdgeSet(LuceneEmbeddingStore store, String project, SemanticNodes nodes,
                                boolean[] excluded, EdgeConfig config, ProgressListener listener)
            throws IOException {
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        int nodeCount = nodes.size();
        if (nodeCount == 0) {
            return new EdgeSet();
        }

        NeighbourLists neighbours = searchTopK(store, project, nodes, excluded, config, progress);
        return edgesOf(nodes, excluded, neighbours, config);
    }

    /** top-k neighbours per node index, scores in the same order (descending). */
    private record NeighbourLists(int[][] nodes, double[][] scores) {}

    /**
     * Cap for the auto thread count. The flat brute-force kNN scan is <b>memory-bandwidth-bound</b>,
     * not CPU-bound: each query streams the whole vector store (~92 MB for 22.5k × 1024-d), so
     * beyond a few threads the memory subsystem saturates and every thread slows down. Measured on
     * an M5 Max (18 cores): 1→85 s, 2→68 s, 4→61 s, 8→135 s, 18→159 s. The sweet spot is a small
     * number of threads, so the auto default caps there instead of using all cores (which is the
     * <em>worst</em> choice). Override per machine via {@code parallelism} if its bandwidth differs.
     */
    private static final int AUTO_PARALLELISM_CAP = 4;

    private NeighbourLists searchTopK(
            LuceneEmbeddingStore store, String project, SemanticNodes nodes, boolean[] excluded,
            EdgeConfig config, ProgressListener listener) throws IOException {
        int parallelism = config.parallelism() <= 0
                ? Math.min(Runtime.getRuntime().availableProcessors(), AUTO_PARALLELISM_CAP)
                : config.parallelism();
        int nodeCount = nodes.size();
        int[][] topK = new int[nodeCount][];
        double[][] topKScore = new double[nodeCount][];
        int[] processed = {0};
        log.info("Semantic kNN search for " + project + ": " + nodeCount
                + " queries on " + parallelism + " thread(s)");
        long startNanos = System.nanoTime();

        ThreadFactory factory = new ThreadFactory() {
            private final AtomicInteger sequence = new AtomicInteger();

            @Override
            public Thread newThread(Runnable runnable) {
                Thread thread = new Thread(runnable, "semantic-knn-" + sequence.incrementAndGet());
                thread.setDaemon(true);
                return thread;
            }
        };

        try (ExecutorService pool = parallelism <= 1
                ? null
                : Executors.newFixedThreadPool(parallelism, factory)) {
            try {
                store.streamVectorChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project),
                        batch -> processBatchUnchecked(store, project, batch, nodes, excluded, config,
                                pool, topK, topKScore, processed, nodeCount, listener));
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }

        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;
        log.info("Semantic kNN search for " + project + " done in " + elapsedMs
                + " ms (" + String.format("%.1f", nodeCount * 1000.0 / Math.max(1, elapsedMs))
                + " queries/s)");
        return new NeighbourLists(topK, topKScore);
    }

    /** Consumer body of the kNN pass; the streaming reader cannot declare checked exceptions. */
    private void processBatchUnchecked(LuceneEmbeddingStore store, String project,
                                       List<VectorChunk> batch, SemanticNodes nodes, boolean[] excluded,
                                       EdgeConfig config, ExecutorService pool, int[][] topK,
                                       double[][] topKScore, int[] processed, int nodeCount,
                                       ProgressListener listener) {
        try {
            processBatch(store, project, batch, nodes, excluded, config, pool, topK, topKScore,
                    processed, nodeCount, listener);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void processBatch(LuceneEmbeddingStore store, String project, List<VectorChunk> batch,
                              SemanticNodes nodes, boolean[] excluded, EdgeConfig config,
                              ExecutorService pool, int[][] topK, double[][] topKScore,
                              int[] processed, int nodeCount, ProgressListener listener)
            throws IOException {
        List<Future<Neighbours>> futures = new ArrayList<>(batch.size());
        for (VectorChunk chunk : batch) {
            Integer node = nodes.indexOf(chunk.nodeId());
            if (node == null || excluded[node] || chunk.vector() == null) {
                continue;
            }
            NeighbourQuery query = new NeighbourQuery(chunk.vector(), node);
            if (pool == null) {
                storeTopK(topK, topKScore, searchNeighbours(store, project, query, nodes, excluded, config));
                listener.update(++processed[0], nodeCount);
            } else {
                futures.add(pool.submit(
                        () -> searchNeighbours(store, project, query, nodes, excluded, config)));
            }
        }
        for (Future<Neighbours> future : futures) {
            try {
                storeTopK(topK, topKScore, future.get());
                listener.update(++processed[0], nodeCount);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Interrupted while building semantic edges", e);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof IOException io) {
                    throw io;
                }
                throw new IOException("kNN search failed", cause);
            }
        }
    }


    private static void storeTopK(int[][] topK, double[][] topKScore, Neighbours found) {
        topK[found.node()] = found.neighbours();
        topKScore[found.node()] = found.scores();
    }

    /** Query vector of one node plus its dense index. */
    private record NeighbourQuery(float[] vector, int node) {}

    /** Neighbours of one node: node indices, best first, and the matching scores. */
    private record Neighbours(int node, int[] neighbours, double[] scores) {}

    /** One kNN search plus the input/mutual pre-filtering for a single chunk. */
    private Neighbours searchNeighbours(LuceneEmbeddingStore store, String project,
                                        NeighbourQuery query, SemanticNodes nodes,
                                        boolean[] excluded, EdgeConfig config) throws IOException {
        int ownIndex = query.node();
        String ownUnit = nodes.unitId(ownIndex);
        Embedding embedding = Embedding.from(query.vector());
        int window = Math.max(config.k(), MIN_NEIGHBOUR_WINDOW);
        while (true) {
            List<EmbeddingMatch<TextSegment>> matches = store.searchKnn(
                    embedding, window + 1, config.minScore(),
                    new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project));
            int[] neighbours = new int[config.k()];
            double[] scores = new double[config.k()];
            int count = 0;
            for (EmbeddingMatch<TextSegment> match : matches) {
                Integer neighbourIndex = nodes.indexOf(match.embeddingId());
                if (neighbourIndex == null || neighbourIndex == ownIndex || excluded[neighbourIndex]) {
                    continue;
                }
                if (match.score() < config.minScore()) {
                    continue;
                }
                // Parts of the same document are not neighbours — see edgesOf().
                String neighbourUnit = nodes.unitId(neighbourIndex);
                if (ownUnit != null && ownUnit.equals(neighbourUnit)) {
                    continue;
                }
                neighbours[count] = neighbourIndex;
                scores[count] = match.score();
                if (++count >= config.k()) {
                    break;
                }
            }
            boolean exhausted = matches.size() < window + 1;
            if (count >= config.k() || exhausted || window >= MAX_NEIGHBOUR_WINDOW) {
                return new Neighbours(ownIndex, Arrays.copyOf(neighbours, count), Arrays.copyOf(scores, count));
            }
            window = Math.min(MAX_NEIGHBOUR_WINDOW, window * 2);
        }
    }

    /**
     * Turns the top-k lists into an edge set: same-unit parts and code↔code pairs are dropped,
     * and with {@code requireMutual} an edge survives only if both nodes list each other.
     */
    private EdgeSet edgesOf(SemanticNodes nodes, boolean[] excluded, NeighbourLists neighbours,
                            EdgeConfig config) {
        EdgeSet edges = new EdgeSet();
        int[][] topK = neighbours.nodes();
        for (int node = 0; node < nodes.size(); node++) {
            int[] neighboursOfNode = topK[node];
            if (neighboursOfNode == null) {
                continue;
            }
            for (int neighbour : neighboursOfNode) {
                if (excluded[neighbour]) {
                    continue;
                }
                if (nodes.unitId(node) != null && nodes.unitId(node).equals(nodes.unitId(neighbour))) {
                    continue;
                }
                if (!nodes.isDoc(node) && !nodes.isDoc(neighbour)) {
                    continue;
                }
                if (config.requireMutual() && !isMutual(topK, neighbour, node)) {
                    continue;
                }
                edges.add(node, neighbour, strengthOf(neighbours, node, neighbour));
            }
        }
        return edges;
    }

    /** The score the first direction reported, like the old score-keyed edge map. */
    private static double strengthOf(NeighbourLists neighbours, int node, int neighbour) {
        int[] neighboursOfNode = neighbours.nodes()[node];
        for (int i = 0; i < neighboursOfNode.length; i++) {
            if (neighboursOfNode[i] == neighbour) {
                return neighbours.scores()[node][i];
            }
        }
        return 0d;
    }

    private static boolean isMutual(int[][] topK, int node, int candidate) {
        int[] neighboursOfNode = topK[node];
        if (neighboursOfNode == null) {
            return false;
        }
        for (int neighbour : neighboursOfNode) {
            if (neighbour == candidate) {
                return true;
            }
        }
        return false;
    }
}
