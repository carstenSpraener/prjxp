package de.spraener.prjxp.lpvisualbasic.syntax;

/**
 * A field (class-level variable/constant) of a {@link VisualBasicType}.
 *
 * @param name     the field name
 * @param typeName the declared type text
 * @param line     the 0-based line of the declaration
 */
public record VisualBasicField(String name, String typeName, int line) {
}
