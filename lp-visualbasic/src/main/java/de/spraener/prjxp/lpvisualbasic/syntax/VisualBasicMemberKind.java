package de.spraener.prjxp.lpvisualbasic.syntax;

/**
 * The kind of a Visual Basic member (procedure / property accessor).
 *
 * <p>{@code PROPERTY_GET}/{@code PROPERTY_LET}/{@code PROPERTY_SET} come from
 * {@code Property Get|Let|Set}; plain {@code PROPERTY} from a bare {@code Property}.
 */
public enum VisualBasicMemberKind {
    SUB, FUNCTION, PROPERTY, PROPERTY_GET, PROPERTY_LET, PROPERTY_SET
}
