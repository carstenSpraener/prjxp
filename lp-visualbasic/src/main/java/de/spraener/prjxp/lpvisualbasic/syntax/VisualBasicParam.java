package de.spraener.prjxp.lpvisualbasic.syntax;

/**
 * A parameter of a {@link VisualBasicMember}.
 *
 * @param name     the parameter name (without {@code ByVal}/{@code ByRef} modifiers)
 * @param typeName the declared type text, or {@code null} when the declaration has no {@code As} clause
 */
public record VisualBasicParam(String name, String typeName) {
}
