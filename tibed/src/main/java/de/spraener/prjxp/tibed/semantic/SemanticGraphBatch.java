package de.spraener.prjxp.tibed.semantic;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.graph.SignatureMetadata;
import de.spraener.prjxp.common.language.LeidenWeighter;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.SemanticGraphSidecar;
import de.spraener.prjxp.common.model.WeightedEdge;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.lucene.VectorChunk;
import de.spraener.prjxp.tibed.progress.ProgressListener;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Log
public class SemanticGraphBatch {

    private static final String NODE_ID_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.SEMANTIC_NODE_ID;
    private static final String CLUSTER_ID_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.SEMANTIC_CLUSTER_ID;
    private static final String NEIGHBOURS_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + SignatureMetadata.SEMANTIC_NEIGHBOURS;

    /** Maximum number of semantic neighbours written per chunk. */
    static final int MAX_SEMANTIC_NEIGHBOURS = 10;

    private final SemanticEdgeBuilder edgeBuilder;
    private final BoilerplateDetector boilerplateDetector;
    private final LeidenWeighter leidenWeighter;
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
     * {@code listener}: the kNN search (the dominant cost) as (completedQueries, input.size()),
     * plus a final tick (input.size(), input.size()) once clustering/upsert/sidecar are done.
     * A {@code null} listener is treated as NOOP.
     */
    public void run(String project, LuceneEmbeddingStore store, String embeddingModel,
                    ProgressListener listener) throws IOException {
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        PrjXPConfig.SemanticGraphConfig graphConfig = config.getSemanticGraph();
        if (graphConfig == null || !graphConfig.isEnabled()) {
            return;
        }
        if (graphConfig.isCalibrate()) {
            calibrateGamma(project, store, graphConfig);
            return;
        }

        List<VectorChunk> projectChunks = store.readAllVectors(projectFilter(project));
        BoilerplateDetector.Result filtered = boilerplateDetector.filter(
                edgeBuilder.selectInputChunks(projectChunks),
                graphConfig.getBoilerplateMinFiles());
        List<VectorChunk> input = filtered.graphInput();
        EdgeConfig edgeConfig = edgeConfigOf(graphConfig);
        List<SemanticEdge> edges = input.isEmpty()
                ? List.of()
                : edgeBuilder.buildSemanticEdges(store, project, input, edgeConfig, progress);
        List<String> nodeIds = input.stream().map(VectorChunk::nodeId).toList();
        List<WeightedEdge> weightedEdges = edges.stream()
                .map(edge -> new WeightedEdge(edge.source(), edge.target(), edge.strength()))
                .toList();
        Map<String, String> clusterByNode = input.isEmpty()
                ? Map.of()
                : leidenWeighter.clusterWeighted(nodeIds, weightedEdges, graphConfig.getGamma());
        Map<String, Long> clusterSizes = clusterByNode.values().stream()
                .collect(Collectors.groupingBy(cluster -> cluster, Collectors.counting()));

        // Node id → logical chunk id of the semantic-graph members, plus undirected adjacency of
        // the semantic edges: both feed the semantic_neighbours metadata of the pointer block.
        Map<String, String> nodeIdToChunkId = input.stream()
                .collect(Collectors.toMap(VectorChunk::nodeId, VectorChunk::id, (a, b) -> a));
        Map<String, Set<String>> adjacency = new HashMap<>();
        for (SemanticEdge edge : edges) {
            adjacency.computeIfAbsent(edge.source(), k -> new LinkedHashSet<>()).add(edge.target());
            adjacency.computeIfAbsent(edge.target(), k -> new LinkedHashSet<>()).add(edge.source());
        }

        Set<String> graphNodeIds = input.stream().map(VectorChunk::nodeId).collect(Collectors.toSet());
        List<VectorChunk> updates = new ArrayList<>(projectChunks.size());
        for (VectorChunk chunk : projectChunks) {
            boolean inGraph = graphNodeIds.contains(chunk.nodeId());
            String clusterId = inGraph ? clusterByNode.get(chunk.nodeId()) : null;
            if (clusterId == null || clusterSizes.getOrDefault(clusterId, 0L) < 2) {
                clusterId = null;
            }

            Map<String, String> metadataPatch = new HashMap<>();
            // null deletes the key in the Lucene document: chunks outside the graph input
            // (suppressed boilerplate, non-input chunks) must not carry graph metadata.
            metadataPatch.put(NODE_ID_FIELD, inGraph ? chunk.nodeId() : null);
            metadataPatch.put(CLUSTER_ID_FIELD, clusterId);
            metadataPatch.put(NEIGHBOURS_FIELD,
                    inGraph ? semanticNeighbours(chunk, adjacency, nodeIdToChunkId) : null);
            updates.add(new VectorChunk(chunk.nodeId(), chunk.id(), chunk.project(), chunk.part(),
                    null, null, metadataPatch));
        }

        store.upsertAll(updates);
        writeSidecar(project, input.size(), filtered, graphConfig, embeddingModel);
        if (!input.isEmpty()) {
            progress.update(input.size(), input.size());   // final tick: the whole phase is done
        }
        log.info("Semantic graph for " + project + ": " + input.size() + " nodes"
                + boilerplateLog(filtered)
                + ", " + edges.size() + " edges, " + clusterSizes.size() + " clusters, "
                + updates.size() + " project documents refreshed");
    }

    /** The suppression summary for the run log, empty when nothing was excluded. */
    private static String boilerplateLog(BoilerplateDetector.Result filtered) {
        if (filtered.excludedChunks() == 0) {
            return "";
        }
        return " (" + filtered.excludedChunks() + " boilerplate chunks in "
                + filtered.distinctFingerprints() + " text groups across "
                + filtered.excludedFiles() + " files excluded)";
    }

    private void calibrateGamma(
            String project, LuceneEmbeddingStore store, PrjXPConfig.SemanticGraphConfig graphConfig)
            throws IOException {
        List<VectorChunk> input = boilerplateDetector.filter(
                edgeBuilder.selectInputChunks(store.readAllVectors(projectFilter(project))),
                graphConfig.getBoilerplateMinFiles()).graphInput();
        EdgeConfig edgeConfig = edgeConfigOf(graphConfig);
        List<SemanticEdge> edges = input.isEmpty()
                ? List.of()
                : edgeBuilder.buildSemanticEdges(store, project, input, edgeConfig);
        List<String> nodeIds = input.stream().map(VectorChunk::nodeId).toList();
        List<WeightedEdge> weightedEdges = edges.stream()
                .map(edge -> new WeightedEdge(edge.source(), edge.target(), edge.strength()))
                .toList();

        log.info("Calibrating gamma for " + input.size() + " nodes and " + edges.size() + " edges");
        for (int step = 1; step <= 20; step++) {
            double gamma = step / 10.0;
            Map<String, String> clusters = leidenWeighter.clusterWeighted(nodeIds, weightedEdges, gamma);
            Map<String, Long> sizes = clusters.values().stream()
                    .collect(Collectors.groupingBy(cluster -> cluster, Collectors.counting()));
            long multiNodeClusters = sizes.values().stream().filter(size -> size > 1).count();
            long largestCluster = sizes.values().stream().mapToLong(Long::longValue).max().orElse(0);
            log.info(String.format("gamma=%.1f -> %d clusters (%d multi-node), max size %d",
                    gamma, sizes.size(), multiNodeClusters, largestCluster));
        }
    }

    private EdgeConfig edgeConfigOf(PrjXPConfig.SemanticGraphConfig graphConfig) {
        return new EdgeConfig(
                graphConfig.getK(), graphConfig.getThreshold(), graphConfig.isRequireMutual(),
                graphConfig.getParallelism());
    }

    private Filter projectFilter(String project) {
        return new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project);
    }

    /**
     * Comma-separated chunk ids of the chunk's semantic neighbours, or {@code null} to delete the
     * key (non-input chunks — e.g. methods — never appear in the semantic graph).
     */
    private String semanticNeighbours(VectorChunk chunk, Map<String, Set<String>> adjacency,
                                      Map<String, String> nodeIdToChunkId) {
        Set<String> neighbourNodeIds = adjacency.get(chunk.nodeId());
        if (neighbourNodeIds == null || neighbourNodeIds.isEmpty()) {
            return null;
        }
        String neighbours = neighbourNodeIds.stream()
                .map(nodeIdToChunkId::get)
                .filter(Objects::nonNull)
                .limit(MAX_SEMANTIC_NEIGHBOURS)
                .collect(Collectors.joining(SignatureMetadata.LIST_SEPARATOR));
        return neighbours.isEmpty() ? null : neighbours;
    }

    private void writeSidecar(
            String project, int chunkCount, BoilerplateDetector.Result filtered,
            PrjXPConfig.SemanticGraphConfig graphConfig, String embeddingModel) throws IOException {
        SemanticGraphSidecar sidecar = new SemanticGraphSidecar(
                embeddingModel,
                graphConfig.getGamma(),
                graphConfig.getThreshold(),
                graphConfig.getK(),
                graphConfig.isRequireMutual(),
                chunkCount,
                graphConfig.getBoilerplateMinFiles(),
                filtered.excludedChunks(),
                Instant.now().toString());
        Path indexParent = Path.of(config.getEmbeddingStoreLucene().getIndexPath())
                .toAbsolutePath()
                .getParent();
        Path sidecarPath = indexParent.resolve("semantic-graph-" + project + ".json");
        Files.createDirectories(sidecarPath.getParent());
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(sidecarPath.toFile(), sidecar);
    }
}
