package de.spraener.prjxp.lpjcl.syntax;

/**
 * An {@code INCLUDE MEMBER=name} reference.
 *
 * @param member the member name (upper-cased)
 * @param line   0-based index of the {@code INCLUDE} statement's line
 */
public record JclInclude(String member, int line) {
}
