package de.spraener.prjxp.lpcobol.syntax;

/** target: literal or identifier as written (without quotes); literal = quoted in the source. */
public record CobolProgramRef(String target, CobolRefKind kind, int line, boolean literal) {}
