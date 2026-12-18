package de.spraener.prjxp.lptypescript.syntax;

import java.util.List;

/**
 * A type declaration (class, interface, enum or type alias).
 *
 * @param name             the declared type name (generics cut off: {@code Foo<T>} is {@code Foo})
 * @param id               {@code module + "." + name}
 * @param kind             the declaration kind
 * @param startLine        0-based line of the declaration
 * @param endLine          exclusive end line (line after the closing brace, or the file end)
 * @param extendsTypes     the raw {@code extends} clause entries (e.g. {@code "Base<T>"},
 *                         {@code "A"}); at most one for classes, several for interfaces;
 *                         empty for enums/aliases
 * @param implementsTypes  the raw {@code implements} clause entries; only for classes
 * @param fields           the fields with an explicit type annotation, in line order
 * @param members          all method-like lines inside {@code [startLine + 1, endLine)} whose
 *                         name is not a control-flow keyword (nested classes' methods are
 *                         included as well); interface method signatures are included as
 *                         {@link TypeScriptMemberKind#INTERFACE_SIGNATURE} members
 */
public record TypeScriptType(
        String name,
        String id,
        TypeScriptTypeKind kind,
        int startLine,
        int endLine,
        List<String> extendsTypes,
        List<String> implementsTypes,
        List<TypeScriptField> fields,
        List<TypeScriptMember> members) {

    /**
     * The Phase-01 shape: a class or interface without the Phase-03 fields.
     *
     * @param name      the declared type name
     * @param id        {@code module + "." + name}
     * @param startLine 0-based line of the declaration
     * @param endLine   exclusive end line
     * @param members   the members
     */
    public TypeScriptType(String name, String id, int startLine, int endLine,
                          List<TypeScriptMember> members) {
        this(name, id, TypeScriptTypeKind.CLASS, startLine, endLine,
                List.of(), List.of(), List.of(), members);
    }
}
