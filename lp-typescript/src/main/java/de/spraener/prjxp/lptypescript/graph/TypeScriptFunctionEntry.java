package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;

/**
 * A top-level function entry of the {@link TypeScriptSymbolIndex}: the surviving
 * function of a duplicate-id merge (largest line span wins) plus its file.
 *
 * @param function the surviving function; its id is the graph node id
 * @param relFile  the project-relative path of the file the function was declared in
 */
public record TypeScriptFunctionEntry(TypeScriptFunction function, String relFile) {
}
