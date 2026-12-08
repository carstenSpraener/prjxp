package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicMember;

/**
 * A {@link VisualBasicMember} together with its owning type id and the project-relative file it
 * was declared in.
 *
 * @param member  the member
 * @param typeId  the id of the owning type
 * @param relFile the project-relative file of the declaration, {@code /} separators
 */
public record VisualBasicMemberEntry(VisualBasicMember member, String typeId, String relFile) {

    /** {@code typeId + "." + member.idName()} — the graph node id (byte-identical to the chunker). */
    public String nodeId() {
        return typeId + "." + member.idName();
    }
}
