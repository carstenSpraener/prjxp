package de.spraener.prjxp.lpvisualbasic.syntax;

import java.util.List;

/**
 * The structural model of one Visual Basic source file.
 *
 * <p>{@code types} may contain more than one entry; the chunker only consumes
 * {@link #primaryType()} — exactly the current chunker semantics. Each type carries
 * <em>its own</em> members (the graph needs all of them); the primary type additionally
 * carries every member found in the whole-file scan, which is how the chunker keeps
 * creating method chunks for members that sit outside the first container.
 *
 * @param fileBaseName the file name without extension
 * @param moduleName   the module name: first container name, else {@code Attribute VB_Name}, else the file base name
 * @param types        the types in declaration order; never empty (one {@code IMPLICIT} type when no container)
 * @param lines        the file's physical lines (raw, unmasked)
 * @param headerToLine the exclusive end line of the leading header block (blank/Imports/Option/Attribute VB_ lines)
 */
public record VisualBasicFileModel(
        String fileBaseName,
        String moduleName,
        List<VisualBasicType> types,
        List<String> lines,
        int headerToLine
) {
    /** First type; for a container file this is the only chunked one. */
    public VisualBasicType primaryType() {
        return types.get(0);
    }

    /** {@code primaryType().members()}. */
    public List<VisualBasicMember> members() {
        return primaryType().members();
    }

    /** {@code primaryType().id()}. */
    public String parentId() {
        return primaryType().id();
    }

    /** {@code parentId() + "." + member.idName()}. */
    public String memberId(VisualBasicMember member) {
        return parentId() + "." + member.idName();
    }
}
