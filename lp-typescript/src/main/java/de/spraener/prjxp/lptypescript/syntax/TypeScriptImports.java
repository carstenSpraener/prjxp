package de.spraener.prjxp.lptypescript.syntax;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses single-line {@code import} statements of a TypeScript file.
 * <p>
 * Supported forms:
 * <pre>
 * import { A, B as C } from './x';
 * import type { T } from './x';
 * import D from './x';
 * import D, { A } from './x';
 * import * as NS from './x';
 * import './x';                      // side effect
 * </pre>
 * Not supported (yields {@code null}, never an error): multi-line imports,
 * {@code export ... from}, {@code import x = require(...)}.
 */
public final class TypeScriptImports {

    private static final Pattern SIDE_EFFECT = Pattern.compile("^import\\s+(['\"])([^'\"]+)\\1\\s*;?\\s*$");
    private static final Pattern FROM = Pattern.compile("\\bfrom\\s+(['\"])([^'\"]+)\\1\\s*;?\\s*$");
    private static final Pattern NAMESPACE = Pattern.compile("^\\*\\s+as\\s+([\\w$]+)\\s*$");
    private static final Pattern DEFAULT = Pattern.compile("^([\\w$]+)\\s*$");
    private static final Pattern NAMED_AS = Pattern.compile("^([\\w$]+)\\s+as\\s+([\\w$]+)$");
    private static final Pattern NAMED_PLAIN = Pattern.compile("^([\\w$]+)$");

    private TypeScriptImports() {
    }

    /**
     * Parses the line as an import statement.
     *
     * @param relFile the project-relative path of the importing file (carried into the result)
     * @param line    the source line
     * @return the parsed import, or {@code null} when the line is not a parsable import statement
     */
    public static TypeScriptImport parse(String relFile, String line) {
        if (line == null) {
            return null;
        }
        String text = line.trim();
        if (!text.startsWith("import")) {
            return null;
        }
        if (text.length() > "import".length() && Character.isLetterOrDigit(text.charAt("import".length()))) {
            return null;   // "importX" is not an import
        }

        Matcher sideEffect = SIDE_EFFECT.matcher(text);
        if (sideEffect.matches()) {
            return new TypeScriptImport(relFile, sideEffect.group(2), null, null, Map.of(), false);
        }

        Matcher from = FROM.matcher(text);
        if (!from.find()) {
            return null;   // multi-line import, export-from, require() — not supported
        }
        String modulePath = from.group(2);
        String clause = text.substring("import".length(), from.start()).trim();

        boolean typeOnly = false;
        if (startsWithKeyword(clause, "type")) {
            typeOnly = true;
            clause = clause.substring("type".length()).trim();
        }

        String defaultLocal = null;
        String namespaceLocal = null;
        Map<String, String> named = new LinkedHashMap<>();

        Matcher namespace = NAMESPACE.matcher(clause);
        if (namespace.matches()) {
            namespaceLocal = namespace.group(1);
        } else {
            for (String part : splitTopLevelCommas(clause)) {
                if (part.startsWith("{")) {
                    String inside = part.substring(1, part.lastIndexOf('}'));
                    for (String entry : splitTopLevelCommas(inside)) {
                        Matcher as = NAMED_AS.matcher(entry);
                        if (as.matches()) {
                            named.put(as.group(2), as.group(1));
                        } else {
                            Matcher plain = NAMED_PLAIN.matcher(entry);
                            if (plain.matches()) {
                                named.put(plain.group(1), plain.group(1));
                            } else {
                                return null;   // unsupported named entry
                            }
                        }
                    }
                } else {
                    Matcher def = DEFAULT.matcher(part);
                    if (!def.matches()) {
                        return null;   // unsupported clause part
                    }
                    defaultLocal = def.group(1);
                }
            }
        }

        return new TypeScriptImport(relFile, modulePath, defaultLocal, namespaceLocal,
                Map.copyOf(named), typeOnly);
    }

    /** {@code true} when {@code text} starts with the keyword followed by whitespace or end. */
    private static boolean startsWithKeyword(String text, String keyword) {
        if (text.length() < keyword.length() || !text.regionMatches(0, keyword, 0, keyword.length())) {
            return false;
        }
        return text.length() == keyword.length() || Character.isWhitespace(text.charAt(keyword.length()));
    }

    /** Splits on top-level commas; nested {@code <...>}, {@code (...)}, {@code [...]} and {@code {...}} stay together. */
    private static List<String> splitTopLevelCommas(String text) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '<' || c == '(' || c == '[' || c == '{') {
                depth++;
            } else if (c == '>' || c == ')' || c == ']' || c == '}') {
                depth--;
            } else if (c == ',' && depth == 0) {
                String part = text.substring(start, i).trim();
                if (!part.isEmpty()) {
                    result.add(part);
                }
                start = i + 1;
            }
        }
        String last = text.substring(start).trim();
        if (!last.isEmpty()) {
            result.add(last);
        }
        return result;
    }
}
