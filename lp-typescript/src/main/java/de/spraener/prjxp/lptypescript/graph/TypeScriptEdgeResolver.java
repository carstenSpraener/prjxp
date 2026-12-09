package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptField;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptParam;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptTypeKind;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Resolves the declared type references of the indexed types and members to the six
 * structural edge types of this phase: {@code EXTENDS}, {@code IMPLEMENTS}, {@code FIELD},
 * {@code PARAM}, {@code RETURN} and {@code GENERIC_ARG}.
 *
 * <p>Only references that resolve to an in-project type node produce an edge (see
 * {@link TypeScriptTypeResolver}); framework types, primitives and ambiguous names produce
 * none. References to type aliases produce none (aliases carry no edges). Self edges (a type
 * extending itself, a field of its own type) are dropped. {@code CONTAINS} edges are added
 * by the builder, not here; no {@code IMPORT} edge is ever emitted.
 *
 * <p>The result is deterministic: deduplicated by {@code (type, source, target)} and sorted
 * by {@code (type, source, target)}.
 */
public final class TypeScriptEdgeResolver {

    private final TypeScriptSymbolIndex index;
    private final TypeScriptTypeResolver typeResolver;

    public TypeScriptEdgeResolver(TypeScriptSymbolIndex index, TypeScriptTypeResolver typeResolver) {
        this.index = index;
        this.typeResolver = typeResolver;
    }

    /** All resolved edges, deduplicated and sorted by {@code (type, source, target)}. */
    public List<GraphEdge> resolve() {
        Set<GraphEdge> edges = new LinkedHashSet<>();

        for (TypeScriptTypeEntry typeEntry : index.types()) {
            String typeId = typeEntry.type().id();
            String relFile = typeEntry.relFile();
            for (String raw : typeEntry.type().extendsTypes()) {
                addEdge(edges, EdgeType.EXTENDS, typeId, raw, relFile);
            }
            for (String raw : typeEntry.type().implementsTypes()) {
                addEdge(edges, EdgeType.IMPLEMENTS, typeId, raw, relFile);
            }
            for (TypeScriptField field : typeEntry.type().fields()) {
                if (field.typeName() != null) {
                    addTypeTextEdges(edges, EdgeType.FIELD, typeId, field.typeName(), relFile);
                }
            }
        }

        for (TypeScriptMemberEntry memberEntry : index.members()) {
            String nodeId = memberEntry.nodeId();
            String relFile = memberEntry.relFile();
            for (TypeScriptParam param : memberEntry.member().params()) {
                if (param.typeName() != null) {
                    addTypeTextEdges(edges, EdgeType.PARAM, nodeId, param.typeName(), relFile);
                }
            }
            if (memberEntry.member().returnTypeName() != null) {
                addTypeTextEdges(edges, EdgeType.RETURN, nodeId, memberEntry.member().returnTypeName(), relFile);
            }
        }

        List<GraphEdge> sorted = new ArrayList<>(edges);
        sorted.sort(Comparator.comparing(GraphEdge::type)
                .thenComparing(GraphEdge::source)
                .thenComparing(GraphEdge::target));
        return sorted;
    }

    /**
     * Resolves the raw type text and adds the edge when it resolves to an in-project type
     * that is not a type alias and not the source itself.
     */
    private void addEdge(Set<GraphEdge> edges, EdgeType type, String source, String rawTypeText, String relFile) {
        String target = typeResolver.resolve(rawTypeText, relFile).orElse(null);
        if (target == null || target.equals(source)) {
            return;
        }
        index.typeById(target).ifPresent(entry -> {
            if (entry.type().kind() != TypeScriptTypeKind.TYPE_ALIAS) {
                edges.add(new GraphEdge(source, target, type, false));
            }
        });
    }

    /**
     * Adds the main edge ({@code FIELD}/{@code PARAM}/{@code RETURN}) for every ref of the
     * type text, plus {@code GENERIC_ARG} edges for all generic arguments (recursively).
     */
    private void addTypeTextEdges(Set<GraphEdge> edges, EdgeType mainType, String source,
                                  String rawTypeText, String relFile) {
        for (TypeScriptTypeRef ref : TypeScriptTypeRef.parse(rawTypeText)) {
            addEdge(edges, mainType, source, ref.rawText(), relFile);
            addGenericArgEdges(edges, source, ref, relFile);
        }
    }

    /** Adds {@code GENERIC_ARG} edges for the ref's generic arguments, recursively. */
    private void addGenericArgEdges(Set<GraphEdge> edges, String source,
                                    TypeScriptTypeRef ref, String relFile) {
        for (TypeScriptTypeRef arg : ref.genericArgs()) {
            addEdge(edges, EdgeType.GENERIC_ARG, source, arg.rawText(), relFile);
            addGenericArgEdges(edges, source, arg, relFile);
        }
    }
}
