package de.spraener.prjxp.lptypescript.syntax;

import java.util.List;

/**
 * A method-like member of a {@link TypeScriptType}.
 *
 * @param name             the extracted method name (group 3 of the method pattern)
 * @param id               {@code typeId + "." + name}
 * @param kind             the member kind
 * @param startLine        0-based line of the signature
 * @param endLine          exclusive end line (line after the closing brace, or the file end;
 *                         {@code startLine + 1} for interface signatures)
 * @param docStartLine     0-based start of the JSDoc block above the signature; -1 when there is none
 * @param params           the parsed parameters of the signature line
 * @param returnTypeName   the raw return type text as written; {@code null} when there is none
 * @param isStatic         {@code true} when the signature carries a {@code static} modifier
 */
public record TypeScriptMember(
        String name,
        String id,
        TypeScriptMemberKind kind,
        int startLine,
        int endLine,
        int docStartLine,
        List<TypeScriptParam> params,
        String returnTypeName,
        boolean isStatic) {

    /**
     * The Phase-01 shape: a method without the Phase-03 fields.
     *
     * @param name         the extracted method name
     * @param id           {@code typeId + "." + name}
     * @param startLine    0-based line of the signature
     * @param endLine      exclusive end line
     * @param docStartLine 0-based start of the JSDoc block; -1 when there is none
     */
    public TypeScriptMember(String name, String id, int startLine, int endLine, int docStartLine) {
        this(name, id, TypeScriptMemberKind.METHOD, startLine, endLine, docStartLine,
                List.of(), null, false);
    }
}
