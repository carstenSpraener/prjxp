package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptType;

/**
 * A type entry of the {@link TypeScriptSymbolIndex}: the merged type (the first
 * occurrence's declaration carrying the concatenated, per-id-merged member list)
 * plus the file the type was first declared in.
 *
 * @param type    the merged type; its id is the graph node id
 * @param relFile the project-relative path of the first declaration
 */
public record TypeScriptTypeEntry(TypeScriptType type, String relFile) {
}
