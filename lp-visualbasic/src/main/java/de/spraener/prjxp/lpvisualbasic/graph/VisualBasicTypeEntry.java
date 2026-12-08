package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicType;

/**
 * A {@link VisualBasicType} together with the project-relative file it was declared in.
 *
 * <p>For a {@code Partial Class} spread over several files the entry carries the <em>merged</em>
 * type (members and fields concatenated) but keeps the {@code relFile} of the first declaration
 * (by sorted {@code relFile}, then declaration order).
 *
 * @param type    the type (merged when the id is declared in several files)
 * @param relFile the project-relative file of the first declaration, {@code /} separators
 */
public record VisualBasicTypeEntry(VisualBasicType type, String relFile) {
}
