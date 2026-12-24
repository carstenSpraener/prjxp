package de.spraener.prjxp.tibed.semantic;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.language.LeidenWeighter;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.SemanticGraphSidecar;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.lucene.VectorChunk;
import de.spraener.prjxp.tibed.progress.ProgressListener;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Enrichment stage that clusters the semantic graph of one project and stamps the result onto
 * its chunks.
 * <p>
 * The batch is a <b>streaming</b> pipeline: node table, boilerplate fingerprints, top-k lists,
 * edges and cluster labels are primitives, and the index is read in batches (twice: stored
 * fields for the node table, vectors for the kNN queries). Nothing is held per chunk, so a
 * project with millions of chunks needs no more heap than one with ten thousand — which is what
 * makes the phase usable for a large code base.
 */
@Service
@RequiredArgsConstructor
@Log
public class SemanticGraphBatch {

    private final SemanticEdgeBuilder edgeBuilder;
    private final BoilerplateDetector boilerplateDetector;
    private final LeidenWeighter leidenWeighter;
    private final GraphMetadataPatcher metadataPatcher;
    private final PrjXPConfig config;
    private final ObjectMapper objectMapper;

    /** Legacy entry point: assumes the global embedding model (standalone/single-project mode). */
    public void run(String project, LuceneEmbeddingStore store) throws IOException {
        run(project, store, config.getEmbedding().getModelName());
    }

    /**
     * Runs the semantic-graph batch and records {@code embeddingModel} in the sidecar, so the
     * calibration metadata names the model that actually produced the vectors.
     */
    public void run(String project, LuceneEmbeddingStore store, String embeddingModel) throws IOException {
        run(project, store, embeddingModel, ProgressListener.NOOP);
    }

    /**
     * Like {@link #run(String, LuceneEmbeddingStore, String)} but reports progress via
     * {@code listener}: the kNN search (the dominant cost) as (completedQueries, nodeCount),
     * plus a final tick (nodeCount, nodeCount) once clustering/upsert/sidecar are done.
     * A {@code null} listener is treated as NOOP.
     */
    public void run(String project, LuceneEmbeddingStore store, String embeddingModel,
                    ProgressListener listener) throws IOException {
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        PrjXPConfig.SemanticGraphConfig graphConfig = config.getSemanticGraph();
        if (graphConfig == null || !graphConfig.isEnabled()) {
            return;
        }

        // ---- Pass 1: node table + boilerplate fingerprints (stored fields only, no vectors) ----
        SemanticNodes.Builder builder = SemanticNodes.builder();
        BoilerplateIndex boilerplate = boilerplateDetector.index(graphConfig.getBoilerplateMinFiles());
        List<String> fingerprints = new ArrayList<>();
        store.streamStoredChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project), batch -> {
            for (VectorChunk chunk : batch) {
                if (!edgeBuilder.isSemanticNode(chunk)) {
                    continue;
                }
                boolean added = !builder.contains(chunk.nodeId());
                builder.add(chunk.nodeId(), chunk.id(), edgeBuilder.isDocMime(chunk));
                if (added) {
                    String fingerprint = BoilerplateIndex.fingerprintOf(chunk.content());
                    fingerprints.add(fingerprint);
                    boilerplate.addFingerprint(fingerprint, fileOf(chunk));
                }
            }
        });
        SemanticNodes nodes = builder.build();

        if (graphConfig.getMaxNodes() > 0 && nodes.size() > graphConfig.getMaxNodes()) {
            log.warning("Semantic graph for " + project + " skipped: " + nodes.size()
                    + " graph nodes exceed prjxp.semanticGraph.maxNodes=" + graphConfig.getMaxNodes()
                    + " (raise or disable the ceiling if this machine can afford the run)");
            return;
        }

        boolean[] excluded = new boolean[nodes.size()];
        int excludedChunks = 0;
        for (int node = 0; node < nodes.size(); node++) {
            if (boilerplate.isBoilerplateFingerprint(fingerprints.get(node))) {
                excluded[node] = true;
                excludedChunks++;
            }
        }

        if (graphConfig.isCalibrate()) {
            calibrateGamma(project, store, nodes, excluded, graphConfig);
            return;
        }

        // ---- Pass 2: one kNN query per graph node, vectors streamed per batch ----
        EdgeSet edges = edgeBuilder.buildEdgeSet(store, project, nodes, excluded,
                edgeConfigOf(graphConfig), progress);

        // ---- Leiden over the graph nodes only (boilerplate/foreign nodes stay outside) ----
        int[] graphIndexOf = new int[nodes.size()];
        List<Integer> nodeOfGraphIndex = new ArrayList<>(nodes.size());
        for (int node = 0; node < nodes.size(); node++) {
            if (excluded[node]) {
                graphIndexOf[node] = -1;
            } else {
                graphIndexOf[node] = nodeOfGraphIndex.size();
                nodeOfGraphIndex.add(node);
            }
        }
        int[] clusterOfGraph = cluster(nodes, edges, nodeOfGraphIndex, graphConfig.getGamma());
        int[] clusterLabel = new int[nodes.size()];
        int[] clusterSizes = new int[maxLabel(clusterOfGraph) + 1];
        for (int node = 0; node < nodes.size(); node++) {
            int label = graphIndexOf[node] < 0 ? -1 : clusterOfGraph[graphIndexOf[node]];
            clusterLabel[node] = label;
            if (label >= 0) {
                clusterSizes[label]++;
            }
        }

        // ---- Write metadata page by page ----
        long written = metadataPatcher.patch(project, store,
                new GraphMetadataPatcher.Input(nodes, clusterLabel, clusterSizes,
                        edges.toCsr(nodes.size())),
                GraphMetadataPatcher.DEFAULT_PAGE_SIZE);

        writeSidecar(project, nodeOfGraphIndex.size(), excludedChunks, graphConfig, embeddingModel);
        if (nodes.size() > 0) {
            progress.update(nodes.size(), nodes.size());   // final tick: the whole phase is done
        }
        log.info("Semantic graph for " + project + ": " + nodes.size() + " nodes"
                + boilerplateLog(boilerplate, excludedChunks)
                + ", " + edges.size() + " edges, " + (clusterSizes.length - 1) + " clusters, "
                + written + " project documents refreshed");
    }

    /**
     * Runs Leiden on the graph nodes, with primitive edge arrays in node indices. Isolated nodes
     * (no edge survived the filters) keep their own singleton cluster, exactly as before.
     */
    private int[] cluster(SemanticNodes nodes, EdgeSet edges, List<Integer> nodeOfGraphIndex,
                          double gamma) {
        int graphSize = nodeOfGraphIndex.size();
        if (graphSize == 0) {
            return new int[0];
        }
        int[] indexOfNode = new int[nodes.size()];
        java.util.Arrays.fill(indexOfNode, -1);
        for (int graphIndex = 0; graphIndex < graphSize; graphIndex++) {
            indexOfNode[nodeOfGraphIndex.get(graphIndex)] = graphIndex;
        }

        int[] sources = new int[edges.size()];
        int[] targets = new int[edges.size()];
        double[] strengths = new double[edges.size()];
        int kept = 0;
        for (int edge = 0; edge < edges.size(); edge++) {
            int source = indexOfNode[edges.source(edge)];
            int target = indexOfNode[edges.target(edge)];
            if (source < 0 || target < 0) {
                continue;
            }
            sources[kept] = source;
            targets[kept] = target;
            strengths[kept] = edges.strength(edge);
            kept++;
        }
        if (kept < sources.length) {
            sources = java.util.Arrays.copyOf(sources, kept);
            targets = java.util.Arrays.copyOf(targets, kept);
            strengths = java.util.Arrays.copyOf(strengths, kept);
        }
        return leidenWeighter.clusterWeighted(graphSize, sources, targets, strengths, gamma);
    }

    /**
     * Runs the clustering for a range of resolutions and logs the outcome — the tuning path used
     * during E2E calibration. Nothing is written to the index or the sidecar.
     */
    private void calibrateGamma(String project, LuceneEmbeddingStore store, SemanticNodes nodes,
                                boolean[] excluded, PrjXPConfig.SemanticGraphConfig graphConfig)
            throws IOException {
        EdgeSet edges = edgeBuilder.buildEdgeSet(store, project, nodes, excluded,
                edgeConfigOf(graphConfig), ProgressListener.NOOP);
        List<Integer> nodeOfGraphIndex = new ArrayList<>(nodes.size());
        for (int node = 0; node < nodes.size(); node++) {
            if (!excluded[node]) {
                nodeOfGraphIndex.add(node);
            }
        }
        log.info("Calibrating gamma for " + nodeOfGraphIndex.size() + " nodes and "
                + edges.size() + " edges");
        for (int step = 1; step <= 20; step++) {
            double gamma = step / 10.0;
            int[] clusters = cluster(nodes, edges, nodeOfGraphIndex, gamma);
            int[] sizes = new int[maxLabel(clusters) + 1];
            for (int label : clusters) {
                sizes[label]++;
            }
            long multiNode = 0;
            int largest = 0;
            for (int size : sizes) {
                if (size > 1) {
                    multiNode++;
                }
                largest = Math.max(largest, size);
            }
            log.info(String.format("gamma=%.1f -> %d clusters (%d multi-node), max size %d",
                    gamma, sizes.length, multiNode, largest));
        }
    }

    /** The chunk's file, or null (the boilerplate index maps that to one shared bucket). */
    private static String fileOf(VectorChunk chunk) {
        return chunk.metadata() == null ? null : chunk.metadata().get(PxChunk.PXCHUNK_FILE);
    }

    private static int maxLabel(int[] labels) {
        int max = -1;
        for (int label : labels) {
            max = Math.max(max, label);
        }
        return max;
    }

    /** The suppression summary for the run log, empty when nothing was excluded. */
    private static String boilerplateLog(BoilerplateIndex boilerplate, int excludedChunks) {
        if (excludedChunks == 0) {
            return "";
        }
        return " (" + excludedChunks + " boilerplate chunks in "
                + boilerplate.distinctFingerprints() + " text groups across "
                + boilerplate.excludedFiles() + " files excluded)";
    }

    private EdgeConfig edgeConfigOf(PrjXPConfig.SemanticGraphConfig graphConfig) {
        return new EdgeConfig(
                graphConfig.getK(), graphConfig.getThreshold(), graphConfig.isRequireMutual(),
                graphConfig.getParallelism());
    }

    private void writeSidecar(
            String project, int nodeCount, int excludedChunks,
            PrjXPConfig.SemanticGraphConfig graphConfig, String embeddingModel) throws IOException {
        SemanticGraphSidecar sidecar = new SemanticGraphSidecar(
                embeddingModel,
                graphConfig.getGamma(),
                graphConfig.getThreshold(),
                graphConfig.getK(),
                graphConfig.isRequireMutual(),
                nodeCount,
                graphConfig.getBoilerplateMinFiles(),
                excludedChunks,
                Instant.now().toString());
        Path indexParent = Path.of(config.getEmbeddingStoreLucene().getIndexPath())
                .toAbsolutePath()
                .getParent();
        Path sidecarPath = indexParent.resolve("semantic-graph-" + project + ".json");
        Files.createDirectories(sidecarPath.getParent());
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(sidecarPath.toFile(), sidecar);
    }
}
