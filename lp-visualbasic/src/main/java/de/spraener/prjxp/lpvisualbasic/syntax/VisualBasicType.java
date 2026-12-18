package de.spraener.prjxp.lpvisualbasic.syntax;

import java.util.List;

/**
 * A type declaration (Class/Module/Interface/Structure) or the synthesized {@code IMPLICIT} unit.
 *
 * <p>{@code id} is the chunk-compatible id: for the first container {@code moduleName + "." + name};
 * for the synthesized {@code IMPLICIT} type it is {@code moduleName} itself. The scanner fills it;
 * no consumer recomputes it. For a second container in the same file {@code id} is
 * {@code moduleName + "." + name} as well, where {@code moduleName} is the <em>first</em>
 * container's name — this mirrors the chunker's naming space and never collides with the first type.
 *
 * @param name            the declared type name (or the module name for {@code IMPLICIT})
 * @param id              the chunk-compatible id, see above
 * @param kind            the type kind
 * @param startLine       the 0-based line of the declaration (0 for {@code IMPLICIT})
 * @param endLine         the exclusive end line (the line after {@code End ...}; the file size for {@code IMPLICIT})
 * @param inherits        the raw type texts from {@code Inherits A, B} (may be empty)
 * @param implementsTypes the raw type texts from {@code Implements A, B} (may be empty)
 * @param fields          the fields declared at type level
 * @param members         the members of this type
 */
public record VisualBasicType(
        String name,
        String id,
        VisualBasicTypeKind kind,
        int startLine,
        int endLine,
        List<String> inherits,
        List<String> implementsTypes,
        List<VisualBasicField> fields,
        List<VisualBasicMember> members
) {
}
