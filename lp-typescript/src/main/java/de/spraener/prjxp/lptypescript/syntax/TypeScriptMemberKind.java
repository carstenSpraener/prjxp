package de.spraener.prjxp.lptypescript.syntax;

/**
 * The kind of a {@link TypeScriptMember}.
 * <p>
 * {@code METHOD} and {@code CONSTRUCTOR} are the kinds the chunker has always produced chunks
 * for; {@code INTERFACE_SIGNATURE} is graph-only (Phase 03): it appears as a method node with
 * a {@code CONTAINS} edge in the code graph but carries no chunk (the chunker skips it).
 */
public enum TypeScriptMemberKind {
    /** A regular method. */
    METHOD,
    /** A {@code constructor} method. */
    CONSTRUCTOR,
    /** A one-line method signature of an interface (graph-only, no chunk). */
    INTERFACE_SIGNATURE
}
