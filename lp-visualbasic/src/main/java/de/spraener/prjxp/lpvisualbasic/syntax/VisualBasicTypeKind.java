package de.spraener.prjxp.lpvisualbasic.syntax;

/**
 * The kind of a Visual Basic type declaration.
 *
 * <p>{@code IMPLICIT} = no container keyword in the file (a VBA/`.bas` module unit or a loose script).
 */
public enum VisualBasicTypeKind {
    CLASS, MODULE, INTERFACE, STRUCTURE, IMPLICIT
}
