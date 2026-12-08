package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicField;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicParam;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves the declared type references of the indexed types and members to the five
 * non-structural edge types of this phase: {@code EXTENDS}, {@code IMPLEMENTS}, {@code FIELD},
 * {@code PARAM} and {@code RETURN}.
 *
 * <p>Only references that resolve to an in-project type node produce an edge (see
 * {@link VisualBasicTypeResolver}); framework types, {@code .NET} base types and ambiguous
 * names produce none. Self edges (a type extending itself, a field of its own type) are
 * dropped. {@code CONTAINS} edges are added by the builder, not here.
 *
 * <p>The result is deterministic: deduplicated by {@code (source, target, type)} and sorted by
 * {@code (type, source, target)}.
 */
public final class VisualBasicEdgeResolver {

    private final VisualBasicSymbolIndex index;
    private final VisualBasicTypeResolver typeResolver;

    public VisualBasicEdgeResolver(VisualBasicSymbolIndex index, VisualBasicTypeResolver typeResolver) {
        this.index = index;
        this.typeResolver = typeResolver;
    }

    /** All resolved edges of the graph, deduplicated and sorted by {@code (type, source, target)}. */
    public List<GraphEdge> resolve() {
        Set<GraphEdge> edges = new LinkedHashSet<>();
        for (VisualBasicTypeEntry typeEntry : index.types()) {
            String typeId = typeEntry.type().id();
            for (String raw : typeEntry.type().inherits()) {
                addEdge(edges, EdgeType.EXTENDS, typeId, raw);
            }
            for (String raw : typeEntry.type().implementsTypes()) {
                addEdge(edges, EdgeType.IMPLEMENTS, typeId, raw);
            }
            for (VisualBasicField field : typeEntry.type().fields()) {
                addEdge(edges, EdgeType.FIELD, typeId, field.typeName());
            }
        }
        for (VisualBasicMemberEntry memberEntry : index.members()) {
            String nodeId = memberEntry.nodeId();
            for (VisualBasicParam param : memberEntry.member().params()) {
                if (param.typeName() != null) {
                    addEdge(edges, EdgeType.PARAM, nodeId, param.typeName());
                }
            }
            if (memberEntry.member().returnTypeName() != null) {
                addEdge(edges, EdgeType.RETURN, nodeId, memberEntry.member().returnTypeName());
            }
        }
        List<GraphEdge> sorted = new ArrayList<>(edges);
        sorted.sort(Comparator.comparing(GraphEdge::type)
                .thenComparing(GraphEdge::source)
                .thenComparing(GraphEdge::target));
        return sorted;
    }

    /** Resolves the raw type text and adds the edge when it is in-project and not a self edge. */
    private void addEdge(Set<GraphEdge> edges, EdgeType type, String source, String rawTypeText) {
        String target = typeResolver.resolveTypeId(rawTypeText).orElse(null);
        if (target == null || target.equals(source)) {
            return;
        }
        edges.add(new GraphEdge(source, target, type, false));
    }
}
