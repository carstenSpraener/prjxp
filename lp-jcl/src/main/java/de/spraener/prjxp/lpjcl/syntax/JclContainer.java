package de.spraener.prjxp.lpjcl.syntax;

import java.util.List;

/**
 * A JCL container: a {@code JOB} or a {@code PROC}/{@code PEND} block.
 *
 * @param name     the container name (label upper-cased; fallback file base)
 * @param proc     {@code true} for a {@code PROC} container, {@code false} for a {@code JOB}
 * @param fromLine 0-based index of the container's first physical line (the {@code JOB}/{@code PROC} card)
 * @param toLine   0-based index of the container's last physical line
 * @param steps    the container's steps in file order
 */
public record JclContainer(String name, boolean proc, int fromLine, int toLine,
                           List<JclStep> steps) {
}
