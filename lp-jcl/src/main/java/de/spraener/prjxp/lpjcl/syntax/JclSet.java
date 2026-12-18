package de.spraener.prjxp.lpjcl.syntax;

/**
 * A {@code SET name=value} symbol.
 *
 * @param name  the symbol name (upper-cased)
 * @param value the value (upper-cased, trimmed)
 * @param line  0-based index of the {@code SET} statement's line
 */
public record JclSet(String name, String value, int line) {
}
