package de.spraener.prjxp.lptypescript.syntax;

/**
 * A parameter of a {@link TypeScriptMember} signature.
 *
 * @param name        the parameter name (modifiers stripped, trailing {@code ?} removed)
 * @param typeName    the raw type text as written; {@code null} when the parameter has no
 *                    type annotation (no {@code PARAM} edge is produced for it)
 * @param optional    {@code true} for {@code name?: T}
 * @param rest        {@code true} for {@code ...name: T}
 * @param hasModifier {@code true} when the parameter carried an access modifier
 *                    ({@code public}/{@code private}/{@code protected}/{@code readonly});
 *                    used to detect constructor param-properties (Phase 06)
 */
public record TypeScriptParam(String name, String typeName, boolean optional, boolean rest,
                              boolean hasModifier) {

    /**
     * The Phase-01 shape: a parameter without the Phase-06 modifier flag.
     */
    public TypeScriptParam(String name, String typeName, boolean optional, boolean rest) {
        this(name, typeName, optional, rest, false);
    }
}
