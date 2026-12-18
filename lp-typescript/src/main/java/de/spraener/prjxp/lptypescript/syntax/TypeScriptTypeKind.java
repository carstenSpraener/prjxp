package de.spraener.prjxp.lptypescript.syntax;

/**
 * The kind of a {@link TypeScriptType} declaration.
 * <p>
 * {@code CLASS} and {@code INTERFACE} are the kinds the chunker has always produced chunks for;
 * {@code ENUM} and {@code TYPE_ALIAS} are graph-only kinds (Phase 03): they appear as type
 * nodes in the code graph but carry no chunk (the chunker skips them).
 */
public enum TypeScriptTypeKind {
    /** A {@code class} declaration. */
    CLASS,
    /** An {@code interface} declaration. */
    INTERFACE,
    /** An {@code enum} declaration (graph-only, no chunk). */
    ENUM,
    /** A {@code type} alias declaration (graph-only, no chunk). */
    TYPE_ALIAS
}
