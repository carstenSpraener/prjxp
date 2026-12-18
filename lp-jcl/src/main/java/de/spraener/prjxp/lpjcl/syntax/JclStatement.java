package de.spraener.prjxp.lpjcl.syntax;

/**
 * One logical JCL statement: a {@code //} line plus its continuation lines.
 *
 * @param label     the statement label (text between {@code //} and the first blank); empty for label-less statements
 * @param operation the operation keyword, upper-cased (e.g. {@code EXEC}, {@code DD}); empty if absent
 * @param operands  the operands, trimmed; continuation lines are appended with a space
 * @param fromLine  0-based index of the statement's first physical line
 * @param toLine    0-based index of the statement's last physical line (its continuation lines)
 */
public record JclStatement(String label, String operation, String operands, int fromLine, int toLine) {
}
