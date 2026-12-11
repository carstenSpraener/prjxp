package de.spraener.prjxp.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.SemanticGraphSidecar;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.lucene.VectorChunk;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingMatch;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.apache.commons.lang3.StringUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

@Service
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
@RequiredArgsConstructor
@Log
public class SemanticGraphService {

    private static final String CLUSTER_ID_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.SEMANTIC_CLUSTER_ID;
    private static final String FILE_FIELD = PxChunk.PXCHUNK_FILE;
    private static final String MIME_FIELD = PxChunk.PXCHUNK_MIME_TYPE;
    private static final int DEFAULT_MAX_EDGES = 20;
    private static final int MAX_MAX_EDGES = 100;
    private static final int DEFAULT_TOP_N = 10;
    private static final int MAX_TOP_N = 50;
    private static final int TOP_MEMBERS_PER_CLUSTER = 3;
    /** Members scanned per cluster so that duplicate parts of one file cannot fill the top list. */
    private static final int MEMBER_SCAN_PER_CLUSTER = 24;
    private static final int PREVIEW_CHARS = 120;

    /** Neighbour window growth (in multiples of the requested limit) until other files appear. */
    private static final int NEIGHBOUR_WINDOW_FACTOR = 4;
    private static final int MIN_NEIGHBOUR_WINDOW = 40;
    private static final int MAX_NEIGHBOUR_WINDOW = 400;

    private final LuceneEmbeddingStore store;
    private final ProjectRegistry projectRegistry;
    private final PrjXPConfig config;
    private final ObjectMapper objectMapper;

    public SemanticClusterView semanticCluster(String clusterId, String project, Integer topN) {
        if (StringUtils.isBlank(clusterId)) {
            return SemanticClusterView.unavailable("Parameter 'clusterId' ist erforderlich.");
        }
        String error = ensureSearchableOrError(project);
        if (error != null) {
            return SemanticClusterView.unavailable(error);
        }

        String normalizedClusterId = clusterId.trim();
        Filter projectFilter = projectFilter(project);
        long totalMembers = store.countByMetadata(CLUSTER_ID_FIELD, projectFilter)
                .getOrDefault(normalizedClusterId, 0L);
        if (totalMembers == 0) {
            return SemanticClusterView.unavailable("Cluster nicht gefunden: " + normalizedClusterId);
        }

        int limit = cap(topN, DEFAULT_TOP_N, MAX_TOP_N);
        List<SemanticMember> members = store.searchByMetadata(
                        CLUSTER_ID_FIELD, normalizedClusterId, projectFilter, limit)
                .stream()
                .map(this::toMember)
                .toList();
        return new SemanticClusterView("semantic", project, normalizedClusterId,
                Math.toIntExact(totalMembers), members, null);
    }

    public SemanticNodeView semanticNode(String nodeId, String project, Integer maxEdges) {
        if (StringUtils.isBlank(nodeId)) {
            return SemanticNodeView.unavailable("Parameter 'nodeId' ist erforderlich.");
        }
        String error = ensureSearchableOrError(project);
        if (error != null) {
            return SemanticNodeView.unavailable(error);
        }

        String normalizedNodeId = nodeId.trim();
        try {
            Optional<VectorChunk> optionalChunk = resolveNode(normalizedNodeId, project);
            if (optionalChunk.isEmpty()) {
                return SemanticNodeView.unavailable("Chunk nicht gefunden: " + normalizedNodeId);
            }
            VectorChunk chunk = optionalChunk.get();
            int limit = cap(maxEdges, DEFAULT_MAX_EDGES, MAX_MAX_EDGES);
            double minScore = config.getSemanticGraph().getThreshold();
            String ownFile = chunk.metadata().get(FILE_FIELD);
            List<SemanticNeighbor> neighbors = crossFileNeighbours(chunk, project, ownFile, limit, minScore);
            return new SemanticNodeView("semantic", project, chunk.nodeId(),
                    chunk.metadata().get(FILE_FIELD),
                    chunk.metadata().get(MIME_FIELD),
                    chunk.metadata().get(CLUSTER_ID_FIELD),
                    neighbors,
                    null);
        } catch (IOException e) {
            throw new UncheckedIOException("Failed to read semantic node " + normalizedNodeId, e);
        }
    }

    /**
     * Resolves the node argument. The opaque node id is the primary key, but an agent usually
     * has a <em>file path</em> (from vectorSearch) and no way to obtain the id. Any file path or
     * file name is therefore resolved leniently to that file's first chunk.
     */
    private Optional<VectorChunk> resolveNode(String nodeId, String project) throws IOException {
        Optional<VectorChunk> direct = store.readChunkById(nodeId, project);
        if (direct.isPresent() || !looksLikeFilePath(nodeId)) {
            return direct;
        }
        Filter projectFilter = projectFilter(project);
        String file = bestFileMatch(nodeId, store.countByMetadata(FILE_FIELD, projectFilter).keySet());
        if (file == null) {
            return Optional.empty();
        }
        List<VectorChunk> chunks = store.searchByMetadata(FILE_FIELD, file, projectFilter, 1);
        if (chunks.isEmpty()) {
            return Optional.empty();
        }
        VectorChunk first = chunks.get(0);
        String resolvedId = first.nodeId() != null
                ? first.nodeId()
                : VectorChunk.nodeIdFor(project, first.id(), first.part());
        return store.readChunkById(resolvedId, project);
    }

    /** Exact, then suffix, then basename match against the project's distinct file values. */
    private static String bestFileMatch(String requested, Set<String> files) {
        String normalized = requested.startsWith("/") ? requested : "/" + requested;
        for (String file : files) {
            if (file.equals(requested) || file.equals(normalized)) {
                return file;
            }
        }
        String base = requested.substring(requested.lastIndexOf('/') + 1);
        List<String> candidates = files.stream()
                .filter(file -> file.endsWith("/" + requested)
                        || file.substring(file.lastIndexOf('/') + 1).equals(base))
                .sorted()
                .toList();
        return candidates.isEmpty() ? null : candidates.getFirst();
    }

    /** A path or a file name — base64 node ids contain neither '/' nor a file extension. */
    private static boolean looksLikeFilePath(String candidate) {
        return candidate.contains("/") || candidate.matches(".*\\.[A-Za-z0-9]{1,8}$");
    }

    /**
     * kNN neighbours that point at a <em>different</em> file. Chunks of one document are mutual
     * nearest vectors after fine-grained chunking, so the raw kNN list of a docs project is
     * "the next parts of the same file" — useless for discovery. The window widens until enough
     * other files are covered.
     */
    private List<SemanticNeighbor> crossFileNeighbours(VectorChunk chunk, String project,
                                                       String ownFile, int limit, double minScore)
            throws IOException {
        Filter filter = projectFilter(project);
        Embedding embedding = Embedding.from(chunk.vector());
        int window = Math.max(limit * NEIGHBOUR_WINDOW_FACTOR, MIN_NEIGHBOUR_WINDOW);
        while (true) {
            List<EmbeddingMatch<TextSegment>> matches =
                    store.searchKnn(embedding, window + 1, minScore, filter);
            List<SemanticNeighbor> neighbors = matches.stream()
                    .filter(match -> !match.embeddingId().equals(chunk.nodeId()))
                    .filter(match -> !sameFile(match, ownFile))
                    .limit(limit)
                    .map(this::toNeighbor)
                    .toList();
            if (neighbors.size() >= limit || matches.size() <= window || window >= MAX_NEIGHBOUR_WINDOW) {
                return neighbors;
            }
            window = Math.min(MAX_NEIGHBOUR_WINDOW, window * 2);
        }
    }

    private static boolean sameFile(EmbeddingMatch<TextSegment> match, String file) {
        if (file == null || match.embedded() == null || match.embedded().metadata() == null) {
            return false;
        }
        Object other = match.embedded().metadata().toMap().get(FILE_FIELD);
        return file.equals(other);
    }

    public SemanticOverviewView semanticOverview(String project, Integer topN) {
        String error = ensureSearchableOrError(project);
        if (error != null) {
            return SemanticOverviewView.unavailable(error);
        }

        Filter projectFilter = projectFilter(project);
        Map<String, Long> counts = store.countByMetadata(CLUSTER_ID_FIELD, projectFilter);
        int limit = cap(topN, DEFAULT_TOP_N, MAX_TOP_N);
        List<SemanticClusterSummary> clusters = counts.entrySet().stream()
                .sorted((first, second) -> {
                    int bySize = Long.compare(second.getValue(), first.getValue());
                    return bySize != 0 ? bySize : first.getKey().compareTo(second.getKey());
                })
                .limit(limit)
                .map(entry -> {
                    // Distinct files: a cluster built from many parts of one document must not
                    // report that one file three times.
                    List<String> topFiles = store.searchByMetadata(
                                    CLUSTER_ID_FIELD, entry.getKey(), projectFilter, MEMBER_SCAN_PER_CLUSTER)
                            .stream()
                            .map(chunk -> chunk.metadata().get(FILE_FIELD))
                            .filter(Objects::nonNull)
                            .distinct()
                            .limit(TOP_MEMBERS_PER_CLUSTER)
                            .toList();
                    return new SemanticClusterSummary(
                            entry.getKey(), Math.toIntExact(entry.getValue()), topFiles);
                })
                .toList();
        String model = projectRegistry.embeddingModelNameOf(project);
        if (model == null) {
            model = config.getEmbedding().getModelName();
        }
        return new SemanticOverviewView("semantic", project, counts.size(), clusters,
                model, sidecarWarning(project, model), null);
    }

    private String ensureSearchableOrError(String project) {
        try {
            projectRegistry.ensureSearchable(project);
            return null;
        } catch (UnknownProjectException e) {
            return e.getMessage();
        }
    }

    private Filter projectFilter(String project) {
        return new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project);
    }

    private int cap(Integer requested, int defaultValue, int maxValue) {
        return requested == null || requested < 1 ? defaultValue : Math.min(requested, maxValue);
    }

    private SemanticMember toMember(VectorChunk chunk) {
        String content = chunk.content() == null ? "" : chunk.content();
        String preview = content.length() > PREVIEW_CHARS
                ? content.substring(0, PREVIEW_CHARS) + "…"
                : content;
        return new SemanticMember(chunk.nodeId(),
                chunk.metadata().get(FILE_FIELD),
                chunk.metadata().get(MIME_FIELD),
                preview);
    }

    private SemanticNeighbor toNeighbor(EmbeddingMatch<TextSegment> match) {
        TextSegment segment = match.embedded();
        Map<String, Object> metadata = segment == null ? Map.of() : segment.metadata().toMap();
        Object file = metadata.get(FILE_FIELD);
        Object mime = metadata.get(MIME_FIELD);
        return new SemanticNeighbor(match.embeddingId(),
                file == null ? null : file.toString(),
                mime == null ? null : mime.toString(),
                match.score());
    }

    private String sidecarWarning(String project, String currentModel) {
        Path indexParent = Path.of(config.getEmbeddingStoreLucene().getIndexPath())
                .toAbsolutePath()
                .getParent();
        Path sidecarPath = indexParent.resolve("semantic-graph-" + project + ".json");
        if (!Files.isRegularFile(sidecarPath)) {
            return "Semantic graph sidecar is missing; calibration freshness is unknown.";
        }
        try {
            SemanticGraphSidecar sidecar = objectMapper.readValue(
                    sidecarPath.toFile(), SemanticGraphSidecar.class);
            if (sidecar.model() != null && !sidecar.model().equals(currentModel)) {
                return "Index embedded with model '" + sidecar.model() + "' but the current model is '"
                        + currentModel + "' — clusters may be stale, re-run tibed.";
            }
            return null;
        } catch (IOException e) {
            return "Could not read semantic graph sidecar: " + e.getMessage();
        }
    }
}
