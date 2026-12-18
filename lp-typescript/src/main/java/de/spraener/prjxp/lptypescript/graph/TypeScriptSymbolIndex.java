package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMember;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The project-wide symbol index of a TypeScript run: all scanned sources merged into
 * deterministic type/member/function entry lists.
 * <p>
 * Merge rules (binding):
 * <ol>
 *   <li><b>Types</b> with the same id collapse into one entry: the first occurrence's
 *       declaration (file order, then declaration order), the first occurrence's
 *       {@code relFile}, and the member lists concatenated in that order.</li>
 *   <li><b>Members</b>: exactly one entry per member id — the declaration with the
 *       largest line span ({@code endLine - startLine}) wins; on a tie the earlier one.
 *       (For TS overloads the signature is one line, the implementation several;
 *       "first wins" would drop the implementation and leave call analysis empty.)</li>
 *   <li><b>Functions</b>: same rule as members.</li>
 * </ol>
 * Output order: types by first occurrence, members per type in concatenation order,
 * functions in model order.
 */
public final class TypeScriptSymbolIndex {

    private final List<TypeScriptSourceFile> sources;
    private final List<TypeScriptTypeEntry> types;
    private final List<TypeScriptMemberEntry> members;
    private final List<TypeScriptFunctionEntry> functions;
    private final Map<String, TypeScriptTypeEntry> typeById;
    private final Map<String, List<TypeScriptTypeEntry>> typesBySimpleName;
    private final Map<String, TypeScriptMemberEntry> memberById;
    private final Map<String, List<TypeScriptMemberEntry>> membersByName;
    private final Map<String, List<TypeScriptFunctionEntry>> functionsByName;

    private TypeScriptSymbolIndex(List<TypeScriptSourceFile> sources,
                                  List<TypeScriptTypeEntry> types,
                                  List<TypeScriptMemberEntry> members,
                                  List<TypeScriptFunctionEntry> functions) {
        this.sources = List.copyOf(sources);
        this.types = List.copyOf(types);
        this.members = List.copyOf(members);
        this.functions = List.copyOf(functions);
        Map<String, TypeScriptTypeEntry> byId = new LinkedHashMap<>();
        Map<String, List<TypeScriptTypeEntry>> byName = new LinkedHashMap<>();
        for (TypeScriptTypeEntry t : this.types) {
            byId.put(t.type().id(), t);
            byName.computeIfAbsent(t.type().name(), k -> new ArrayList<>()).add(t);
        }
        this.typeById = Collections.unmodifiableMap(byId);
        this.typesBySimpleName = Collections.unmodifiableMap(byName);
        Map<String, TypeScriptMemberEntry> memberId = new LinkedHashMap<>();
        Map<String, List<TypeScriptMemberEntry>> memberName = new LinkedHashMap<>();
        for (TypeScriptMemberEntry m : this.members) {
            memberId.put(m.nodeId(), m);
            memberName.computeIfAbsent(m.member().name(), k -> new ArrayList<>()).add(m);
        }
        this.memberById = Collections.unmodifiableMap(memberId);
        this.membersByName = Collections.unmodifiableMap(memberName);
        Map<String, List<TypeScriptFunctionEntry>> functionName = new LinkedHashMap<>();
        for (TypeScriptFunctionEntry f : this.functions) {
            functionName.computeIfAbsent(f.function().name(), k -> new ArrayList<>()).add(f);
        }
        this.functionsByName = Collections.unmodifiableMap(functionName);
    }

    /** Merges the given sources (in run order) into a deterministic symbol index. */
    public static TypeScriptSymbolIndex of(List<TypeScriptSourceFile> sources) {
        // Types: first occurrence per id (file order, then declaration order)
        Map<String, TypeScriptType> firstType = new LinkedHashMap<>();
        Map<String, String> typeRelFile = new LinkedHashMap<>();
        // Members: concatenated per type id, plus the surviving declaration per member id
        Map<String, List<TypeScriptMember>> concatenated = new LinkedHashMap<>();
        Map<String, TypeScriptMember> memberWinner = new LinkedHashMap<>();
        Map<String, String> memberRelFile = new LinkedHashMap<>();
        // Functions: surviving declaration per function id, in model order
        Map<String, TypeScriptFunction> functionWinner = new LinkedHashMap<>();
        Map<String, String> functionRelFile = new LinkedHashMap<>();

        for (TypeScriptSourceFile src : sources) {
            for (TypeScriptType type : src.model().types()) {
                firstType.putIfAbsent(type.id(), type);
                typeRelFile.putIfAbsent(type.id(), src.relFile());
                List<TypeScriptMember> list = concatenated.computeIfAbsent(type.id(), k -> new ArrayList<>());
                for (TypeScriptMember member : type.members()) {
                    list.add(member);
                    TypeScriptMember current = memberWinner.get(member.id());
                    if (current == null || span(member) > span(current)) {
                        memberWinner.put(member.id(), member);
                        memberRelFile.put(member.id(), src.relFile());
                    }
                }
            }
            for (TypeScriptFunction function : src.model().functions()) {
                TypeScriptFunction current = functionWinner.get(function.id());
                if (current == null || span(function) > span(current)) {
                    functionWinner.put(function.id(), function);
                    functionRelFile.put(function.id(), src.relFile());
                }
            }
        }

        List<TypeScriptTypeEntry> types = new ArrayList<>();
        List<TypeScriptMemberEntry> members = new ArrayList<>();
        for (Map.Entry<String, TypeScriptType> e : firstType.entrySet()) {
            String typeId = e.getKey();
            TypeScriptType first = e.getValue();
            // One entry per member id, in concatenation order: the winner is one of the
            // concatenated objects, so identity picks it out.
            List<TypeScriptMember> merged = new ArrayList<>();
            for (TypeScriptMember member : concatenated.get(typeId)) {
                if (member == memberWinner.get(member.id())) {
                    merged.add(member);
                }
            }
            TypeScriptType mergedType = new TypeScriptType(
                    first.name(), first.id(), first.kind(), first.startLine(), first.endLine(),
                    first.extendsTypes(), first.implementsTypes(), first.fields(), merged);
            types.add(new TypeScriptTypeEntry(mergedType, typeRelFile.get(typeId)));
            for (TypeScriptMember member : merged) {
                members.add(new TypeScriptMemberEntry(member, typeId, memberRelFile.get(member.id())));
            }
        }

        List<TypeScriptFunctionEntry> functions = new ArrayList<>();
        for (Map.Entry<String, TypeScriptFunction> e : functionWinner.entrySet()) {
            functions.add(new TypeScriptFunctionEntry(e.getValue(), functionRelFile.get(e.getKey())));
        }

        return new TypeScriptSymbolIndex(sources, types, members, functions);
    }

    /** All sources in run order. */
    public List<TypeScriptSourceFile> sources() {
        return sources;
    }

    /** Merged types in first-occurrence order. */
    public List<TypeScriptTypeEntry> types() {
        return types;
    }

    /** Surviving members, per type in concatenation order. */
    public List<TypeScriptMemberEntry> members() {
        return members;
    }

    /** Surviving top-level functions in model order. */
    public List<TypeScriptFunctionEntry> functions() {
        return functions;
    }

    /** The merged type with the given id, if any. */
    public Optional<TypeScriptTypeEntry> typeById(String id) {
        return Optional.ofNullable(typeById.get(id));
    }

    /**
     * The merged types with the given declared (simple) name, in first-occurrence order;
     * empty when none. Case-sensitive — TypeScript names are case-sensitive.
     */
    public List<TypeScriptTypeEntry> typesBySimpleName(String name) {
        return List.copyOf(typesBySimpleName.getOrDefault(name, List.of()));
    }

    /** The surviving member with the given node id, if any (Phase 04 call resolution). */
    public Optional<TypeScriptMemberEntry> memberById(String nodeId) {
        return Optional.ofNullable(memberById.get(nodeId));
    }

    /** All surviving members with the given declared name, in index order (project fallback). */
    public List<TypeScriptMemberEntry> membersByName(String name) {
        return List.copyOf(membersByName.getOrDefault(name, List.of()));
    }

    /** All surviving top-level functions with the given declared name, in index order. */
    public List<TypeScriptFunctionEntry> functionsByName(String name) {
        return List.copyOf(functionsByName.getOrDefault(name, List.of()));
    }

    private static int span(TypeScriptMember member) {
        return member.endLine() - member.startLine();
    }

    private static int span(TypeScriptFunction function) {
        return function.endLine() - function.startLine();
    }
}
