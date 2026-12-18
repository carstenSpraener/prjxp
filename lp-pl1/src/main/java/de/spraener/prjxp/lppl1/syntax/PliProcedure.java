package de.spraener.prjxp.lppl1.syntax;

import java.util.List;

/**
 * A PL/I procedure.
 *
 * <p>{@code name} is the upper-cased simple name; {@code qualifiedName} is the dotted path
 * (top-level = {@code name}, nested = {@code parent.qualifiedName.name}); {@code parent} is
 * the qualified name of the enclosing procedure, or {@code null} for a top-level procedure.
 * {@code fromLine}/{@code toLine} are 0-based physical line indexes. {@code procedures} are
 * the directly nested procedures; {@code labels} the directly owned labelled statement groups.
 */
public record PliProcedure(String name, String qualifiedName, String parent,
                           int fromLine, int toLine,
                           List<PliProcedure> procedures,
                           List<PliLabel> labels) {
}
