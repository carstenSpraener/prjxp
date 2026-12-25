package de.spraener.prjxp.chuno.veto;

import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Project-relative path globs shared by {@code excludePaths} and {@code sourcePaths}.
 * <p>
 * Matching follows the file system the JVM runs on: case-insensitive on Windows,
 * case-sensitive everywhere else. A silently non-matching pattern would be the exact
 * failure mode these lists exist to fix, so the platform decides instead of a hard-coded
 * {@link Pattern} flag.
 */
final class PathGlobs {
    /** True on Windows, where the default file system ignores case. */
    private static final boolean CASE_INSENSITIVE = System.getProperty("os.name", "")
            .toLowerCase(Locale.ROOT)
            .startsWith("windows");

    private static final int PATTERN_FLAGS = CASE_INSENSITIVE
            ? Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE
            : 0;

    /** Compiled globs, keyed by the configured pattern string. */
    private final Map<String, Pattern> compiled = new ConcurrentHashMap<>();

    /** True if the project-relative path matches any glob of the comma-separated list. */
    boolean anyMatches(String csv, Path relative) {
        if (csv == null || csv.isBlank() || relative == null) {
            return false;
        }
        String path = toRelativeSlashPath(relative);
        for (String glob : split(csv)) {
            if (compiled.computeIfAbsent(glob, PathGlobs::globToPattern).matcher(path).matches()) {
                return true;
            }
        }
        return false;
    }

    /** Project-relative path with '/' separators, the form the globs are written in. */
    static String toRelativeSlashPath(Path path) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < path.getNameCount(); i++) {
            if (i > 0) {
                text.append('/');
            }
            text.append(path.getName(i).toString());
        }
        return text.toString();
    }

    /**
     * Minimal glob → regex: {@code **} matches across separators, {@code *} within one segment,
     * {@code ?} a single character. Everything else is literal (so package names with dots or
     * brackets cannot break the pattern).
     */
    static Pattern globToPattern(String glob) {
        String trimmed = glob.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1);
        }
        StringBuilder regex = new StringBuilder("^");
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c == '*') {
                boolean doubleStar = i + 1 < trimmed.length() && trimmed.charAt(i + 1) == '*';
                if (doubleStar) {
                    i++;
                    boolean slashAfter = i + 1 < trimmed.length() && trimmed.charAt(i + 1) == '/';
                    if (slashAfter) {
                        i++;
                        regex.append("(?:.*/)?");
                    } else {
                        regex.append(".*");
                    }
                } else {
                    regex.append("[^/]*");
                }
            } else if (c == '?') {
                regex.append("[^/]");
            } else {
                regex.append(Pattern.quote(String.valueOf(c)));
            }
        }
        regex.append("$");
        return Pattern.compile(regex.toString(), PATTERN_FLAGS);
    }

    /** Splits a comma-separated list into a trimmed set (order-preserving); null-safe. */
    static Set<String> split(String csv) {
        Set<String> set = new LinkedHashSet<>();
        if (csv == null) {
            return set;
        }
        for (String part : csv.split(",")) {
            String s = part.trim();
            if (!s.isEmpty()) {
                set.add(s);
            }
        }
        return set;
    }
}
