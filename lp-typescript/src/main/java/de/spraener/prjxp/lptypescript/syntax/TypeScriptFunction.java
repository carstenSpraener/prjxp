package de.spraener.prjxp.lptypescript.syntax;

/**
 * A top-level (or nested) function declaration.
 *
 * @param name         the extracted function name (group 3 of the function pattern)
 * @param id           {@code module + "." + name}
 * @param startLine    0-based line of the declaration
 * @param endLine      exclusive end line (line after the closing brace, or the file end)
 * @param docStartLine 0-based start of the JSDoc block above the declaration; -1 when there is none
 */
public record TypeScriptFunction(
        String name,
        String id,
        int startLine,
        int endLine,
        int docStartLine) {
}
