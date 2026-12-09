package de.spraener.prjxp.lptypescript.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A single call site extracted from a member body, before resolution.
 *
 * <p>{@code receiver} is {@code null} for an unqualified call ({@code foo()}),
 * {@code "this"}, {@code "super"}, or the receiver identifier ({@code calc} for
 * {@code this.calc.add()} — the regex captures the identifier before the last dot).
 *
 * @param receiver        the receiver text, see above
 * @param memberName      the called member name (or the type name for a constructor call)
 * @param line            the 0-based line of the call site
 * @param constructorCall {@code true} for a {@code new Type(...)} call
 */
public record TypeScriptCallSite(String receiver, String memberName, int line,
                                 boolean constructorCall) {

    /** {@code new Type(} — a constructor call. */
    private static final Pattern NEW_PATTERN =
            Pattern.compile("new\\s+([A-Za-z_$][\\w$]*)\\s*\\(");

    /** {@code [receiver.]name(} — a (possibly qualified) call. */
    private static final Pattern CALL_PATTERN =
            Pattern.compile("(?:\\b([A-Za-z_$][\\w$]*)\\s*\\.\\s*)?([A-Za-z_$][\\w$]*)\\s*\\(");

    /**
     * The Phase-01 declaration patterns (verbatim copies of
     * {@code TypeScriptStructureScanner.METHOD_PATTERN}/{@code FUNCTION_PATTERN}): a body
     * line matching one of them is a nested declaration, not a call, and is skipped.
     */
    private static final Pattern METHOD_PATTERN =
            Pattern.compile("^\\s*(public|private|protected)?\\s*(async\\s+)?(\\w+)\\s*\\(.*\\)\\s*(:\\s*\\S+)?\\s*\\{");
    private static final Pattern FUNCTION_PATTERN =
            Pattern.compile("^\\s*(export\\s+)?(async\\s+)?function\\s+(\\w+)\\s*\\(.*\\)");

    /** Keywords that are never a called member name (case-sensitive). */
    private static final Set<String> KEYWORDS = Set.of(
            "if", "else", "for", "while", "do", "switch", "case", "catch", "finally",
            "try", "throw", "return", "new", "typeof", "instanceof", "delete", "void",
            "await", "yield", "function", "class", "import", "export", "super", "this",
            "constructor", "require");

    /** Whether the name is an exclusion keyword (case-sensitive). */
    public static boolean isKeyword(String name) {
        return name != null && KEYWORDS.contains(name);
    }

    /**
     * Extracts every call site from the masked body lines
     * {@code [startLine + 1, endLine)} — never from the signature line.
     *
     * <p>Rules: declaration lines (Phase-01 method/function patterns) are skipped; a match
     * whose preceding character is {@code .} and which has no captured receiver is a chain
     * continuation ({@code a.b().c()} yields only {@code a.b}) and is discarded; after each
     * processed match the matched text is blanked in a working buffer so it cannot match
     * again. Keyword member names are discarded.
     */
    public static List<TypeScriptCallSite> extract(List<String> maskedBodyLines, int firstLine) {
        List<TypeScriptCallSite> sites = new ArrayList<>();
        for (int i = 0; i < maskedBodyLines.size(); i++) {
            String line = maskedBodyLines.get(i);
            if (line.isEmpty() || isDeclarationLine(line)) {
                continue;
            }
            extractLine(line, firstLine + i, sites);
        }
        return sites;
    }

    /** Whether the line is a nested method/function declaration (skipped, not a call). */
    private static boolean isDeclarationLine(String line) {
        return METHOD_PATTERN.matcher(line).matches() || FUNCTION_PATTERN.matcher(line).matches();
    }

    /** Extracts the call sites of one masked line into {@code sites}. */
    private static void extractLine(String line, int lineNo, List<TypeScriptCallSite> sites) {
        StringBuilder buffer = new StringBuilder(line);
        // Each iteration blanks at least one non-space character, so the loop is bounded
        // by the number of non-space characters of the line.
        int guard = line.length() + 1;
        while (guard-- > 0) {
            Matcher newMatcher = NEW_PATTERN.matcher(buffer);
            boolean hasNew = newMatcher.find();
            Matcher callMatcher = CALL_PATTERN.matcher(buffer);
            boolean hasCall = callMatcher.find();
            if (!hasNew && !hasCall) {
                return;
            }
            if (hasNew && (!hasCall || newMatcher.start() <= callMatcher.start())) {
                String name = newMatcher.group(1);
                blank(buffer, newMatcher.start(), newMatcher.end());
                if (!isKeyword(name)) {
                    sites.add(new TypeScriptCallSite(null, name, lineNo, true));
                }
            } else {
                String name = callMatcher.group(2);
                String receiver = callMatcher.group(1);
                boolean chain = callMatcher.start() > 0
                        && buffer.charAt(callMatcher.start() - 1) == '.';
                blank(buffer, callMatcher.start(), callMatcher.end());
                // A chain continuation only exists without a captured receiver
                // (`.c` in `a.b().c()`); `this.calc.add()` keeps receiver `calc`
                // and is resolved via the scope (stage 3).
                if (!isKeyword(name) && !(chain && receiver == null)) {
                    sites.add(new TypeScriptCallSite(receiver, name, lineNo, false));
                }
            }
        }
    }

    /** Replaces {@code [from, to)} of the buffer with spaces (length preserved). */
    private static void blank(StringBuilder buffer, int from, int to) {
        for (int i = from; i < to && i < buffer.length(); i++) {
            buffer.setCharAt(i, ' ');
        }
    }
}
