package de.spraener.prjxp.tibed.semantic;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * All semantic-graph nodes of one project, densely indexed in first-seen order.
 * <p>
 * The enrichment batch used to hold every chunk of the project (vector, content, metadata) to
 * derive this list. It only ever needed the three scalars per node: the semantic node id, the
 * logical chunk id (the retrieval address) and whether the source MIME is prose. Keeping just
 * those makes the node table irrelevant for the heap, however large the project is.
 */
public final class SemanticNodes {

    private final String[] nodeIds;
    private final String[] unitIds;
    private final boolean[] doc;
    private final Map<String, Integer> indexByNodeId;

    private SemanticNodes(String[] nodeIds, String[] unitIds, boolean[] doc,
                          Map<String, Integer> indexByNodeId) {
        this.nodeIds = nodeIds;
        this.unitIds = unitIds;
        this.doc = doc;
        this.indexByNodeId = indexByNodeId;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Builds a node table from an already materialized chunk list (tests, legacy paths). */
    public static SemanticNodes of(List<SemanticNode> nodes) {
        Builder builder = builder();
        for (SemanticNode node : nodes) {
            builder.add(node.nodeId(), node.unitId(), node.doc());
        }
        return builder.build();
    }

    /** One entry of the node table. */
    public record SemanticNode(String nodeId, String unitId, boolean doc) {}

    public int size() {
        return nodeIds.length;
    }

    public String nodeId(int index) {
        return nodeIds[index];
    }

    /** The logical chunk id (a retrieval address like {@code file#unit}), or null. */
    public String unitId(int index) {
        return unitIds[index];
    }

    /** True when the node's source MIME is a prose/document type. */
    public boolean isDoc(int index) {
        return doc[index];
    }

    /** @return the dense index of the node id, or null when it is not a graph node */
    public Integer indexOf(String nodeId) {
        return indexByNodeId.get(nodeId);
    }

    public List<SemanticNode> asList() {
        List<SemanticNode> nodes = new ArrayList<>(nodeIds.length);
        for (int i = 0; i < nodeIds.length; i++) {
            nodes.add(new SemanticNode(nodeIds[i], unitIds[i], doc[i]));
        }
        return nodes;
    }

    /** Keeps the dense index stable and first-occurrence-wins, like the legacy selection. */
    public static final class Builder {
        private final List<String> nodeIds = new ArrayList<>();
        private final List<String> unitIds = new ArrayList<>();
        private final List<Boolean> doc = new ArrayList<>();
        private final Map<String, Integer> indexByNodeId = new LinkedHashMap<>();

        public Builder add(String nodeId, String unitId, boolean isDoc) {
            if (nodeId == null || nodeId.isBlank() || indexByNodeId.containsKey(nodeId)) {
                return this;
            }
            indexByNodeId.put(nodeId, nodeIds.size());
            nodeIds.add(nodeId);
            unitIds.add(unitId);
            doc.add(isDoc);
            return this;
        }

        /** Skips a node that was recorded earlier only as a candidate. */
        public boolean contains(String nodeId) {
            return indexByNodeId.containsKey(nodeId);
        }

        public SemanticNodes build() {
            String[] ids = nodeIds.toArray(new String[0]);
            String[] units = unitIds.toArray(new String[0]);
            boolean[] docs = new boolean[doc.size()];
            for (int i = 0; i < docs.length; i++) {
                docs[i] = doc.get(i);
            }
            return new SemanticNodes(ids, units, docs, new HashMap<>(indexByNodeId));
        }
    }
}
