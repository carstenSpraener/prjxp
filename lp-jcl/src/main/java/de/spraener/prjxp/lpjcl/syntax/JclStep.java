package de.spraener.prjxp.lpjcl.syntax;

import java.util.List;

/**
 * One JCL step: an {@code EXEC} statement plus its {@code DD} lines and inline SYSIN payload.
 *
 * @param name     the step name (label upper-cased; fallback {@code STEP<n>})
 * @param program  the {@code PGM=} value (upper-cased), or {@code null} when absent
 * @param proc     the {@code PROC=} value (upper-cased), or {@code null} when absent
 * @param fromLine 0-based index of the step's first physical line (the {@code EXEC} line)
 * @param toLine   0-based index of the step's last physical line
 * @param dds      the step's {@code DD} statements in file order
 */
public record JclStep(String name, String program, String proc,
                      int fromLine, int toLine, List<JclDd> dds) {
}
