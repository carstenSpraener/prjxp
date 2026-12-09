package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;

/**
 * One scanned TypeScript source file: the Phase-01 structural model plus the
 * project-relative path used for graph node files.
 *
 * @param model   the structural model of the file
 * @param relFile the project-relative path with {@code /} separators
 *                (e.g. {@code src/app/calculator.ts}); the absolute path when the
 *                file is outside the project root
 */
public record TypeScriptSourceFile(TypeScriptFileModel model, String relFile) {
}
