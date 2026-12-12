package de.spraener.prjxp.lppl1.syntax;

/**
 * A {@code %INCLUDE} or {@code EXEC SQL INCLUDE} reference. {@code member} is the upper-cased
 * member name; {@code line} is the 0-based physical line of the statement.
 */
public record PliInclude(String member, int line) {
}
