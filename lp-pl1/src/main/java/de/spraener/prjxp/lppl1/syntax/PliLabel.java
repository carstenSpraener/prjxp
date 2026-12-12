package de.spraener.prjxp.lppl1.syntax;

/**
 * A labelled statement group inside a procedure. {@code fromLine}/{@code toLine} are 0-based
 * physical line indexes; the label starts at its own statement and ends before the next label,
 * before a directly nested procedure, or before the procedure end.
 */
public record PliLabel(String name, int fromLine, int toLine) {
}
