package de.spraener.prjxp.lppl1;

import java.io.File;
import java.util.Locale;

/**
 * Builds the stable chunk ids of the PL/I pack. Ids are upper case and dot-separated:
 * {@code MAIN} (top-level procedure), {@code MAIN.NESTED} (nested procedure),
 * {@code MAIN.LABEL} (label) and {@code MAIN.PROLOGUE} (header).
 */
public final class PliMemberIds {

    private PliMemberIds() {
    }

    /** Trims and upper-cases. */
    public static String normalize(String raw) {
        return raw == null ? "" : raw.trim().toUpperCase(Locale.ROOT);
    }

    /** {@code "BNKSTMTP.PLI"} → {@code "BNKSTMTP"} (upper-cased, extension stripped). */
    public static String fileBase(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base.toUpperCase(Locale.ROOT);
    }

    /**
     * Prefixes a name-based id with the file name so the host rebases it onto the
     * project-relative path, making it unique per file: same-named procedures in different
     * directories no longer collide on the store identity. The {@code graph_node} and
     * {@code parent} metadata stay name-based (they must keep matching the graph node ids).
     */
    public static String fileScoped(File f, String id) {
        return f.getName() + ":" + id;
    }

    /** {@code MAIN} when {@code parent} is {@code null}, else {@code MAIN.NESTED}. */
    public static String procedureId(String parent, String name) {
        String n = normalize(name);
        return parent == null || parent.isBlank() ? n : normalize(parent) + "." + n;
    }

    /** {@code MAIN.LABEL}. */
    public static String labelId(String procedureId, String label) {
        return normalize(procedureId) + "." + normalize(label);
    }

    /** {@code MAIN.PROLOGUE} (the header id, avoiding a collision with the main procedure). */
    public static String prologueId(File f) {
        return fileBase(f) + ".PROLOGUE";
    }
}
