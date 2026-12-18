package de.spraener.prjxp.lpjcl.syntax;

/**
 * One {@code DD} statement attached to a step.
 *
 * @param name     the DD name (label upper-cased; fallback {@code DD})
 * @param operands the DD operands (e.g. {@code DSN=...}); may be empty
 * @param fromLine 0-based index of the DD's first physical line
 * @param toLine   0-based index of the DD's last physical line
 */
public record JclDd(String name, String operands, int fromLine, int toLine) {
}
