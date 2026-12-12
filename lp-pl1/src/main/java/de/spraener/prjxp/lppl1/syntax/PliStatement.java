package de.spraener.prjxp.lppl1.syntax;

/**
 * One {@code ;}-terminated (or directive) PL/I statement.
 *
 * <p>{@code text} is the comment-stripped statement with internal whitespace collapsed to
 * single spaces. {@code fromLine}/{@code toLine} are 0-based physical line indexes:
 * {@code fromLine} is the first contributing line, {@code toLine} the line of the
 * terminating {@code ;} (or the directive line / last contributing line).
 */
public record PliStatement(String text, int fromLine, int toLine) {
}
