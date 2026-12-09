package de.spraener.prjxp.lptypescript.syntax;

/**
 * A field (property) of a {@link TypeScriptType}.
 * <p>
 * Only lines carrying an explicit type annotation become fields; a declaration without an
 * annotation ({@code private x = 5}) is not a field — the scanner never guesses types.
 *
 * @param name     the field name
 * @param typeName the raw type text as written (e.g. {@code Promise<Foo[]>}); {@code null}
 *                 when the line has no type annotation
 */
public record TypeScriptField(String name, String typeName) {
}
