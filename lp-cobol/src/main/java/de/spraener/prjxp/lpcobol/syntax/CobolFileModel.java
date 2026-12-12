package de.spraener.prjxp.lpcobol.syntax;

import java.util.List;

public record CobolFileModel(CobolSource source, List<CobolProgram> programs) {}
