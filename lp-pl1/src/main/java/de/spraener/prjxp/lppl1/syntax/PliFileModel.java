package de.spraener.prjxp.lppl1.syntax;

import java.util.List;

/**
 * The structural model of one PL/I file, shared by the chunker and the graph builder.
 *
 * <p>{@code rawLines} is the file as read; {@code procedures} are the top-level procedures in
 * line order (nested procedures live in their parent's {@code procedures} list); {@code includes}
 * are the file-wide {@code %INCLUDE}/{@code EXEC SQL INCLUDE} references.
 */
public record PliFileModel(String[] rawLines,
                           List<PliProcedure> procedures,
                           List<PliInclude> includes) {
}
