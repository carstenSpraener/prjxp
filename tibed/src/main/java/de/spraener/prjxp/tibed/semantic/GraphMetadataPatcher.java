package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.graph.SignatureMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.lucene.VectorChunk;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Writes the semantic-graph metadata ({@code semantic_node_id}, {@code leiden_cluster_id},
 * {@code semantic_neighbours}) into the index, page by page.
 * <p>
 * The batch used to build one {@code VectorChunk} per project document and hand the whole list
 * to {@code upsertAll} — one object per chunk on top of everything else. Here the chunks are
 * re-read in pages; only the page is materialized, and the graph itself is primitive arrays.
 */
@Service
public final class GraphMetadataPatcher {

    private static final String NODE_ID_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.SEMANTIC_NODE_ID;
    private static final String CLUSTER_ID_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + GraphMetadata.SEMANTIC_CLUSTER_ID;
    private static final String NEIGHBOURS_FIELD =
            PxChunk.PXCHUNK_METADATA + "." + SignatureMetadata.SEMANTIC_NEIGHBOURS;

    /** Maximum number of semantic neighbours written per chunk. */
    public static final int MAX_SEMANTIC_NEIGHBOURS = 10;

    /** Default page size: small enough for the heap, large enough for one commit per page. */
    public static final int DEFAULT_PAGE_SIZE = 2_048;

    /**
     * @param nodes        dense node table
     * @param clusterLabel Leiden label per node index, {@code -1} for nodes outside the graph
     * @param clusterSizes node count per label
     * @param adjacency    undirected adjacency over node indices
     */
    public record Input(SemanticNodes nodes, int[] clusterLabel, int[] clusterSizes,
                        EdgeSet.Csr adjacency) {}

    /**
     * Patches every document of the project and returns how many were written. Documents that
     * are not graph nodes get {@code null} for all three fields — in Lucene that removes the key,
     * so a chunk that lost its node (boilerplate, changed MIME) does not keep stale metadata.
     */
    public long patch(String project, LuceneEmbeddingStore store, Input input, int pageSize)
            throws IOException {
        int page = pageSize <= 0 ? DEFAULT_PAGE_SIZE : pageSize;

        long[] written = {0};
        store.streamStoredChunks(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, project), batch -> {
            List<VectorChunk> updates = new ArrayList<>(Math.min(page, batch.size()));
            for (VectorChunk chunk : batch) {
                Integer node = input.nodes().indexOf(chunk.nodeId());
                boolean inGraph = node != null && input.clusterLabel()[node] >= 0;
                String clusterId = null;
                if (inGraph) {
                    int label = input.clusterLabel()[node];
                    if (label < input.clusterSizes().length && input.clusterSizes()[label] >= 2) {
                        clusterId = "s" + label;
                    }
                }
                Map<String, String> metadataPatch = new HashMap<>();
                metadataPatch.put(NODE_ID_FIELD, inGraph ? chunk.nodeId() : null);
                metadataPatch.put(CLUSTER_ID_FIELD, clusterId);
                metadataPatch.put(NEIGHBOURS_FIELD,
                        inGraph ? neighboursOf(node, input) : null);
                updates.add(new VectorChunk(chunk.nodeId(), chunk.id(), chunk.project(), chunk.part(),
                        null, null, metadataPatch));
                if (updates.size() >= page) {
                    store.upsertAll(updates);
                    written[0] += updates.size();
                    updates.clear();
                }
            }
            if (!updates.isEmpty()) {
                store.upsertAll(updates);
                written[0] += updates.size();
            }
        });
        return written[0];
    }

    /** Comma-separated chunk ids of the node's semantic neighbours, or null. */
    private String neighboursOf(int node, Input input) {
        int degree = input.adjacency().degree(node);
        if (degree == 0) {
            return null;
        }
        StringBuilder builder = new StringBuilder();
        int emitted = 0;
        for (int offset = 0; offset < degree && emitted < MAX_SEMANTIC_NEIGHBOURS; offset++) {
            String unitId = input.nodes().unitId(input.adjacency().neighbour(node, offset));
            if (unitId == null) {
                continue;
            }
            if (emitted > 0) {
                builder.append(SignatureMetadata.LIST_SEPARATOR);
            }
            builder.append(unitId);
            emitted++;
        }
        return emitted == 0 ? null : builder.toString();
    }
}
