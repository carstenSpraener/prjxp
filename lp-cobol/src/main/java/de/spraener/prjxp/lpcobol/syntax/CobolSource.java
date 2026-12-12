package de.spraener.prjxp.lpcobol.syntax;

import java.util.List;

/** rawLines: the file as read (UTF-8, unchanged). */
public record CobolSource(String[] rawLines, CobolFormat format,
                          List<CobolLogicalLine> codeLines) {}
