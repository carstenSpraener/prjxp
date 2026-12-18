package de.spraener.prjxp.lpcobol.syntax;

/** One MOVE to a data name — literal or not. Used to disqualify propagation. */
public record CobolMoveTarget(String target, int line) {}
