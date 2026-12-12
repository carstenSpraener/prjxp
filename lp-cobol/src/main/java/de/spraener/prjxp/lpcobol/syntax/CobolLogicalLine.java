package de.spraener.prjxp.lpcobol.syntax;

/** One logical (continuation-merged) code line. Indexes are 0-based, inclusive. */
public record CobolLogicalLine(int fromLine, int toLine, String text) {}
