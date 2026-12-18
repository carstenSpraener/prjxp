package de.spraener.prjxp.lpjcl.syntax;

import java.util.List;

/**
 * The parsed JCL source: the raw lines (unchanged) and the logical statements.
 *
 * @param rawLines   the file's lines, unchanged (the trailing empty element of a newline-terminated file is dropped)
 * @param statements the logical statements in file order
 */
public record JclSource(String[] rawLines, List<JclStatement> statements) {
}
