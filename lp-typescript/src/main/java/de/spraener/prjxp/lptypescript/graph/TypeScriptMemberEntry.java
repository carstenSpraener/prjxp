package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptMember;

/**
 * A member entry of the {@link TypeScriptSymbolIndex}: the surviving member of a
 * duplicate-id merge (largest line span wins) plus its declaring type and file.
 *
 * @param member  the surviving member
 * @param typeId  the id of the declaring type (the {@code CONTAINS} edge source)
 * @param relFile the project-relative path of the file the member was declared in
 */
public record TypeScriptMemberEntry(TypeScriptMember member, String typeId, String relFile) {

    /** The graph node id: the member's own id — never reassembled. */
    public String nodeId() {
        return member.id();
    }
}
