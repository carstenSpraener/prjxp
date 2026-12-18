package de.spraener.prjxp.lpjcl.syntax;

import java.util.List;

/**
 * The scanned JCL file: the raw lines, the containers (jobs/procs) with their steps,
 * the {@code SET} symbols and the {@code INCLUDE} members.
 *
 * @param rawLines   the file's lines, unchanged
 * @param containers the containers in file order
 * @param sets       the {@code SET} symbols in file order
 * @param includes   the {@code INCLUDE} members in file order
 */
public record JclFileModel(String[] rawLines, List<JclContainer> containers,
                           List<JclSet> sets, List<JclInclude> includes) {
}
