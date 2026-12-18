package de.spraener.prjxp.lpjcl;

import java.io.File;
import java.util.Locale;

/**
 * Builds the stable chunk ids of the JCL pack. Ids are upper case and dot-separated:
 * {@code CONTAINER} and {@code CONTAINER.STEP}.
 */
public final class JclMemberIds {

    private JclMemberIds() {
    }

    /** Trims blanks and surrounding quotes, then upper-cases. */
    public static String normalize(String raw) {
        if (raw == null) {
            return "";
        }
        String s = raw.trim();
        if (s.length() >= 2) {
            char first = s.charAt(0);
            char last = s.charAt(s.length() - 1);
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                s = s.substring(1, s.length() - 1).trim();
            }
        }
        return s.toUpperCase(Locale.ROOT);
    }

    /** {@code "BNKSTMTP.JCL"} → {@code "BNKSTMTP"} (upper-cased, extension stripped). */
    public static String fileBase(File f) {
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        return base.toUpperCase(Locale.ROOT);
    }

    /**
     * Prefixes a name-based id with the file name so the host rebases it onto the
     * project-relative path, making it unique per file: same-named jobs or procs in different
     * directories no longer collide on the store identity. The {@code graph_node} and
     * {@code parent} metadata stay name-based (they must keep matching the graph node ids).
     */
    public static String fileScoped(File f, String id) {
        return f.getName() + ":" + id;
    }

    /** {@code CONTAINER.STEP}. */
    public static String stepId(String container, String step) {
        return normalize(container) + "." + normalize(step);
    }
}
