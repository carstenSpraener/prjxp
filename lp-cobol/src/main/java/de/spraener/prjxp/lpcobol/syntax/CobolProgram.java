package de.spraener.prjxp.lpcobol.syntax;

import java.util.List;

public record CobolProgram(String name, int fromLine, int toLine,
                           List<CobolParagraph> paragraphs,
                           List<CobolRecord> records,
                           List<CobolCopyRef> copies,
                           List<CobolProgramRef> refs,
                           List<CobolMoveLiteral> moves,
                           List<CobolMoveTarget> moveTargets) {}
