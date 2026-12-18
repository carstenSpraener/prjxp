package de.spraener.prjxp.lpcobol.syntax;

/** literal as written without quotes; target is the receiving data name. */
public record CobolMoveLiteral(String target, String literal, int line) {}
