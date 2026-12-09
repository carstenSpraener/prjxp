package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMember;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Resolves the call sites of every member and top-level function to {@code CALL} edges
 * (method → method, or method → type for a constructor without an explicit constructor
 * node) using the five resolution stages of the phase document.
 *
 * <p>Resolution is deliberately conservative (precision first): a call site that is
 * unresolvable or ambiguous produces <em>no</em> edge — never a guessed one. Self edges
 * (a member calling itself) are dropped, as are targets that are not graph nodes.
 *
 * <p>Stages (first stage with exactly one hit wins):
 * <ol>
 *   <li>{@code receiver == null}: the member in the own type and its {@code extends}
 *       chain; when nothing is found there, the project fallback (exactly one member or
 *       top-level function with this name). {@code receiver == "this"}: the same chain
 *       without the fallback (a {@code this} in a top-level function yields no edge).</li>
 *   <li>{@code receiver == "super"}: the member in the {@code extends} chain, starting at
 *       the direct superclass.</li>
 *   <li>{@code receiver} is a local, parameter or field: its declared type resolved, then
 *       the member in that type and its {@code extends} chain. {@code this.calc.add()}
 *       yields {@code receiver == "calc"} via the regex semantics and lands here.</li>
 *   <li>a constructor call: the resolved type's {@code .constructor} member, or the type
 *       node when no constructor member exists.</li>
 *   <li>{@code receiver} is a type or namespace name: a member of the resolved type
 *       (for a namespace import: the unique member among the module's types).</li>
 * </ol>
 *
 * <p>Constructor delegation ({@code this(...)}) is not resolved: the extraction's keyword
 * exclusion discards {@code this} as a member name, so such a call never becomes a site.
 *
 * <p>Performance: each file is masked exactly once; each member gets exactly one scope.
 *
 * <p>The result is deterministic: deduplicated by {@code (type, source, target)} and sorted
 * by {@code (type, source, target)}.
 */
public final class TypeScriptCallResolver {

    private static final Logger log = Logger.getLogger(TypeScriptCallResolver.class.getName());

    private final TypeScriptSymbolIndex index;
    private final TypeScriptTypeResolver types;
    private final TypeScriptImportIndex imports;
    private final Set<String> nodeIds;

    public TypeScriptCallResolver(TypeScriptSymbolIndex index,
                                  TypeScriptTypeResolver types,
                                  TypeScriptImportIndex imports) {
        this.index = index;
        this.types = types;
        this.imports = imports;
        Set<String> ids = new LinkedHashSet<>();
        for (TypeScriptTypeEntry t : index.types()) {
            ids.add(t.type().id());
        }
        for (TypeScriptMemberEntry m : index.members()) {
            ids.add(m.nodeId());
        }
        for (TypeScriptFunctionEntry f : index.functions()) {
            ids.add(f.function().id());
        }
        this.nodeIds = ids;
    }

    /** All CALL edges of the project, deduplicated and sorted by {@code (type, source, target)}. */
    public List<GraphEdge> resolve() {
        Map<String, List<TypeScriptMemberEntry>> membersByFile = new LinkedHashMap<>();
        for (TypeScriptMemberEntry m : index.members()) {
            membersByFile.computeIfAbsent(m.relFile(), k -> new ArrayList<>()).add(m);
        }
        Map<String, List<TypeScriptFunctionEntry>> functionsByFile = new LinkedHashMap<>();
        for (TypeScriptFunctionEntry f : index.functions()) {
            functionsByFile.computeIfAbsent(f.relFile(), k -> new ArrayList<>()).add(f);
        }

        Set<GraphEdge> edges = new LinkedHashSet<>();
        for (TypeScriptSourceFile src : index.sources()) {
            // One mask per file, not per member
            List<String> masked = TypeScriptTokenizer.mask(src.model().lines());
            for (TypeScriptMemberEntry m : membersByFile.getOrDefault(src.relFile(), List.of())) {
                resolveMember(m, masked, edges);
            }
            for (TypeScriptFunctionEntry f : functionsByFile.getOrDefault(src.relFile(), List.of())) {
                resolveFunction(f, masked, edges);
            }
        }

        List<GraphEdge> sorted = new ArrayList<>(edges);
        sorted.sort(Comparator.comparing(GraphEdge::type)
                .thenComparing(GraphEdge::source)
                .thenComparing(GraphEdge::target));
        return sorted;
    }

    /** Resolves every call site of one member and adds the resulting edges. */
    private void resolveMember(TypeScriptMemberEntry entry, List<String> masked, Set<GraphEdge> edges) {
        TypeScriptMember member = entry.member();
        List<String> bodyLines = bodyLines(masked, member.startLine(), member.endLine());
        TypeScriptMemberScope scope = TypeScriptMemberScope.of(
                entry.typeId(), entry.relFile(), member.params(), bodyLines, index, types, imports);
        for (TypeScriptCallSite site : TypeScriptCallSite.extract(bodyLines, member.startLine() + 1)) {
            addCallEdge(entry.nodeId(), site, scope, entry.relFile(), edges);
        }
    }

    /** Resolves every call site of one top-level function (no enclosing type). */
    private void resolveFunction(TypeScriptFunctionEntry entry, List<String> masked, Set<GraphEdge> edges) {
        TypeScriptFunction function = entry.function();
        List<String> bodyLines = bodyLines(masked, function.startLine(), function.endLine());
        TypeScriptMemberScope scope = TypeScriptMemberScope.of(
                null, entry.relFile(), List.of(), bodyLines, index, types, imports);
        for (TypeScriptCallSite site : TypeScriptCallSite.extract(bodyLines, function.startLine() + 1)) {
            addCallEdge(function.id(), site, scope, entry.relFile(), edges);
        }
    }

    /** The masked body lines {@code [startLine + 1, endLine)} of the declaration. */
    private static List<String> bodyLines(List<String> masked, int startLine, int endLine) {
        List<String> body = new ArrayList<>();
        for (int i = startLine + 1; i < endLine && i < masked.size(); i++) {
            body.add(masked.get(i));
        }
        return body;
    }

    /** Resolves one site and adds the edge when it resolves to a distinct, in-graph target. */
    private void addCallEdge(String sourceId, TypeScriptCallSite site, TypeScriptMemberScope scope,
                             String relFile, Set<GraphEdge> edges) {
        Optional<String> target = resolveTarget(site, scope, relFile);
        if (target.isEmpty()) {
            return;
        }
        String targetId = target.get();
        if (targetId.equals(sourceId)) {
            return;   // self edge
        }
        if (!nodeIds.contains(targetId)) {
            return;   // target not in the graph
        }
        edges.add(new GraphEdge(sourceId, targetId, EdgeType.CALL, false));
    }

    /**
     * Resolves one call site to a target node id, or empty when unresolvable or ambiguous.
     * The stages are tried in order; the first stage with exactly one hit wins.
     */
    private Optional<String> resolveTarget(TypeScriptCallSite site, TypeScriptMemberScope scope,
                                           String relFile) {
        String receiver = site.receiver();
        String name = site.memberName();
        if (name == null || name.isEmpty() || TypeScriptCallSite.isKeyword(name)) {
            return Optional.empty();
        }

        if (site.constructorCall()) {
            return resolveConstructorCall(name, relFile);   // stage 4
        }

        Optional<String> result;
        if (receiver == null) {
            result = resolveOwnMember(name, scope);         // stage 1 (incl. project fallback)
        } else if ("this".equals(receiver)) {
            result = resolveThisMember(name, scope);        // stage 1 without the fallback
        } else if ("super".equals(receiver)) {
            result = resolveSuperMember(name, scope);       // stage 2
        } else {
            String rawType = scope.typeOf(receiver);        // stage 3
            result = rawType != null
                    ? resolveReceiverMember(rawType, name, relFile)
                    : Optional.empty();
            if (result.isEmpty()) {
                result = resolveTypeName(receiver, name, relFile, scope);   // stage 5
            }
        }
        return result;
    }

    /**
     * Stage 1 for an unqualified call: the member in the own type and its {@code extends}
     * chain; when nothing is found there, the project fallback (exactly one member or
     * function with this name).
     */
    private Optional<String> resolveOwnMember(String name, TypeScriptMemberScope scope) {
        String own = scope.enclosingTypeId();
        if (own != null) {
            List<String> matches = memberMatchesInChain(ownChain(own), name);
            if (matches.size() == 1) {
                return Optional.of(matches.get(0));
            }
            if (matches.size() > 1) {
                log.fine("Ambiguous member " + name + " in " + own + " chain (" + matches.size()
                        + " matches); no edge");
                return Optional.empty();
            }
        }
        // Project fallback (only stage 1): exactly one member or function project-wide
        List<TypeScriptMemberEntry> members = index.membersByName(name);
        List<TypeScriptFunctionEntry> functions = index.functionsByName(name);
        if (members.size() + functions.size() == 1) {
            return Optional.of(members.isEmpty()
                    ? functions.get(0).function().id()
                    : members.get(0).nodeId());
        }
        return Optional.empty();
    }

    /**
     * Stage 1 for a {@code this.} call: the member in the own type and its {@code extends}
     * chain, without the project fallback. A {@code this} in a top-level function (no
     * enclosing type) yields no edge.
     */
    private Optional<String> resolveThisMember(String name, TypeScriptMemberScope scope) {
        String own = scope.enclosingTypeId();
        if (own == null) {
            return Optional.empty();
        }
        List<String> matches = memberMatchesInChain(ownChain(own), name);
        if (matches.size() == 1) {
            return Optional.of(matches.get(0));
        }
        if (matches.size() > 1) {
            log.fine("Ambiguous this member " + name + " in " + own + " chain (" + matches.size()
                    + " matches); no edge");
        }
        return Optional.empty();
    }

    /** The own type and its {@code extends} chain, own type first. */
    private List<String> ownChain(String ownTypeId) {
        List<String> chain = new ArrayList<>();
        chain.add(ownTypeId);
        chain.addAll(types.superTypeIds(ownTypeId));
        return chain;
    }

    /** Stage 2: the member in the {@code extends} chain, starting at the direct superclass. */
    private Optional<String> resolveSuperMember(String name, TypeScriptMemberScope scope) {
        String own = scope.enclosingTypeId();
        if (own == null) {
            return Optional.empty();
        }
        List<String> matches = memberMatchesInChain(types.superTypeIds(own), name);
        if (matches.size() == 1) {
            return Optional.of(matches.get(0));
        }
        if (matches.size() > 1) {
            log.fine("Ambiguous super member " + name + " in " + own + " chain (" + matches.size()
                    + " matches); no edge");
        }
        return Optional.empty();
    }

    /** Stage 3: the member in the receiver's resolved type and its {@code extends} chain. */
    private Optional<String> resolveReceiverMember(String rawType, String name, String relFile) {
        Optional<String> typeId = types.resolve(rawType, relFile);
        if (typeId.isEmpty()) {
            return Optional.empty();   // receiver type not resolvable
        }
        List<String> matches = memberMatchesInChain(ownChain(typeId.get()), name);
        if (matches.size() == 1) {
            return Optional.of(matches.get(0));
        }
        if (matches.size() > 1) {
            log.fine("Ambiguous member " + name + " in " + typeId.get() + " chain (" + matches.size()
                    + " matches); no edge");
        }
        return Optional.empty();
    }

    /** Stage 4: {@code new Type(...)} → the type's constructor member, or the type node. */
    private Optional<String> resolveConstructorCall(String typeName, String relFile) {
        Optional<String> typeId = types.resolve(typeName, relFile);
        if (typeId.isEmpty()) {
            return Optional.empty();
        }
        String constructor = typeId.get() + ".constructor";
        if (index.memberById(constructor).isPresent()) {
            return Optional.of(constructor);
        }
        return Optional.of(typeId.get());
    }

    /**
     * Stage 5: the receiver as a type or namespace name → a member of the resolved type.
     * For a namespace import: the unique member among the module's types, else no edge.
     */
    private Optional<String> resolveTypeName(String receiver, String name, String relFile,
                                             TypeScriptMemberScope scope) {
        if (scope.isNamespace(receiver)) {
            List<String> matches = new ArrayList<>();
            for (String typeId : imports.typesOfModule(relFile, receiver)) {
                String candidate = typeId + "." + name;
                if (index.memberById(candidate).isPresent()) {
                    matches.add(candidate);
                }
            }
            if (matches.size() == 1) {
                return Optional.of(matches.get(0));
            }
            if (matches.size() > 1) {
                log.fine("Ambiguous namespace member " + receiver + "." + name
                        + " (" + matches.size() + " matches); no edge");
            }
            return Optional.empty();
        }
        Optional<String> typeId = types.resolve(receiver, relFile);
        if (typeId.isEmpty()) {
            return Optional.empty();
        }
        List<String> matches = memberMatchesInChain(List.of(typeId.get()), name);
        if (matches.size() == 1) {
            return Optional.of(matches.get(0));
        }
        return Optional.empty();
    }

    /** The ids of the members named {@code name} in the given type chain (in chain order). */
    private List<String> memberMatchesInChain(List<String> typeChain, String name) {
        List<String> matches = new ArrayList<>();
        for (String typeId : typeChain) {
            String candidate = typeId + "." + name;
            if (index.memberById(candidate).isPresent()) {
                matches.add(candidate);
            }
        }
        return matches;
    }
}
