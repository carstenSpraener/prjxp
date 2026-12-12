package de.spraener.prjxp.lppl1.syntax;

import java.util.List;

/**
 * A PL/I source file as read: {@code rawLines} is the file exactly as read (UTF-8, tabs
 * preserved, a trailing empty element when the file ends in a line break); {@code statements}
 * are the comment-stripped logical statements.
 */
public record PliSource(String[] rawLines, List<PliStatement> statements) {
}
