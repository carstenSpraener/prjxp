package de.spraener.prjxp.lptypescript.graph;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * A normalised view of one raw TypeScript type text as it appears in source
 * (field/parameter/return type annotations, {@code extends}/{@code implements} clauses).
 *
 * <p>The raw texts are scanner output, e.g. {@code Point}, {@code Promise<Foo[]>},
 * {@code string | null}, {@code ns.Foo}.
 *
 * @param rawText     the original text of this ref (the union/intersection part it was parsed from)
 * @param qualifier   the namespace qualifier of a qualified name ({@code ns.Foo} is {@code ns}),
 *                    or {@code null}
 * @param baseName    the base type name without qualifier, generics and array markers
 * @param genericArgs the parsed generic arguments, in declaration order (recursively parsed,
 *                    at most 3 levels deep)
 */
public record TypeScriptTypeRef(String rawText, String qualifier, String baseName,
                                List<TypeScriptTypeRef> genericArgs) {

    /** TypeScript primitives (case-sensitive); refs to these are dropped. */
    private static final Set<String> PRIMITIVES = Set.of(
            "string", "number", "boolean", "any", "unknown", "void", "never",
            "null", "undefined", "object", "symbol", "bigint", "this", "true", "false");

    /** Generic arguments are parsed at most this many levels deep. */
    private static final int MAX_GENERIC_DEPTH = 3;

    private static final Set<Character> OPEN_BRACKETS = Set.of('<', '(', '[', '{');
    private static final Set<Character> CLOSE_BRACKETS = Set.of('>', ')', ']', '}');

    /**
     * Decomposes a raw type text into 0..n refs: top-level {@code |} (union) and {@code &}
     * (intersection) parts, each normalised. Blank input yields an empty list; parts that are
     * function types, object types, tuples, literals, {@code typeof}/{@code infer} or
     * primitives are dropped.
     */
    public static List<TypeScriptTypeRef> parse(String rawTypeText) {
        List<TypeScriptTypeRef> result = new ArrayList<>();
        if (rawTypeText == null) {
            return result;
        }
        String text = rawTypeText.trim();
        if (text.isEmpty()) {
            return result;
        }
        for (String part : splitTopLevel(text)) {
            TypeScriptTypeRef ref = parseSingle(part, 0);
            if (ref != null) {
                result.add(ref);
            }
        }
        return result;
    }

    /**
     * Like {@link #parse(String)} but with the generic arguments stripped — the base names
     * only, for {@code FIELD}/{@code PARAM}/{@code RETURN} edges.
     */
    public static List<TypeScriptTypeRef> parseBase(String rawTypeText) {
        List<TypeScriptTypeRef> result = new ArrayList<>();
        for (TypeScriptTypeRef ref : parse(rawTypeText)) {
            result.add(new TypeScriptTypeRef(ref.rawText(), ref.qualifier(), ref.baseName(), List.of()));
        }
        return result;
    }

    /** Parses one union/intersection part; {@code null} when the part is dropped. */
    private static TypeScriptTypeRef parseSingle(String rawPart, int depth) {
        String text = rawPart.trim();
        if (text.isEmpty()) {
            return null;
        }

        // leading type modifiers: keyof T, readonly T (also stacked: readonly keyof T)
        boolean changed = true;
        while (changed) {
            changed = false;
            if (startsWithKeyword(text, "keyof")) {
                text = text.substring("keyof".length()).trim();
                changed = true;
            } else if (startsWithKeyword(text, "readonly")) {
                text = text.substring("readonly".length()).trim();
                changed = true;
            }
        }
        if (text.isEmpty()) {
            return null;
        }

        // dropped: function/constructor types (a top-level =>)
        if (topLevelContainsArrow(text)) {
            return null;
        }
        // dropped: object/mapped types
        if (text.charAt(0) == '{') {
            return null;
        }
        // dropped: tuples
        if (text.charAt(0) == '[') {
            return null;
        }
        // dropped: string/template literal types
        char first = text.charAt(0);
        if (first == '\'' || first == '"' || first == '`') {
            return null;
        }
        // dropped: numeric literals
        if (isNumericLiteral(text)) {
            return null;
        }
        // dropped: typeof X, infer X
        if (startsWithKeyword(text, "typeof") || startsWithKeyword(text, "infer")) {
            return null;
        }

        // arrays: T[] (also T[][]) -> T
        while (text.endsWith("[]")) {
            text = text.substring(0, text.length() - 2).trim();
        }
        if (text.isEmpty()) {
            return null;
        }

        // generics: Base<...> -> base + genericArgs (recursively, depth-limited)
        String base = text;
        List<TypeScriptTypeRef> genericArgs = new ArrayList<>();
        int lt = topLevelIndex(text, '<');
        if (lt >= 0 && text.endsWith(">") && matchingClose(text, lt) == text.length()) {
            base = text.substring(0, lt).trim();
            String inside = text.substring(lt + 1, text.length() - 1);
            if (depth < MAX_GENERIC_DEPTH) {
                for (String arg : splitTopLevelCommas(inside)) {
                    TypeScriptTypeRef argRef = parseSingle(arg, depth + 1);
                    if (argRef != null) {
                        genericArgs.add(argRef);
                    }
                }
            }
        }
        if (base.isEmpty()) {
            return null;
        }

        // Array<T> -> T
        if (base.equals("Array") && genericArgs.size() == 1) {
            return genericArgs.get(0);
        }

        // qualified name: ns.Foo -> qualifier ns, baseName Foo
        String name = base;
        String qualifier = null;
        int dot = name.lastIndexOf('.');
        if (dot >= 0) {
            qualifier = name.substring(0, dot);
            name = name.substring(dot + 1);
        }
        if (name.isEmpty() || PRIMITIVES.contains(name)) {
            return null;
        }
        return new TypeScriptTypeRef(rawPart.trim(), qualifier, name, List.copyOf(genericArgs));
    }

    /** {@code true} when {@code text} starts with the keyword followed by whitespace or end. */
    private static boolean startsWithKeyword(String text, String keyword) {
        if (text.length() < keyword.length() || !text.regionMatches(0, keyword, 0, keyword.length())) {
            return false;
        }
        return text.length() == keyword.length() || Character.isWhitespace(text.charAt(keyword.length()));
    }

    /**
     * Whether the {@code >} at {@code i} is part of an arrow ({@code =>}) rather than a
     * closing bracket; in type text an {@code =} only ever introduces an arrow.
     */
    private static boolean isArrowClose(String text, int i) {
        return i > 0 && text.charAt(i - 1) == '=';
    }

    /** {@code true} when {@code text} contains {@code =>} at bracket depth 0 (a function type). */
    private static boolean topLevelContainsArrow(String text) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (OPEN_BRACKETS.contains(c)) {
                depth++;
            } else if (CLOSE_BRACKETS.contains(c) && !isArrowClose(text, i)) {
                depth--;
            } else if (c == '=' && depth == 0 && i + 1 < text.length() && text.charAt(i + 1) == '>') {
                return true;
            }
        }
        return false;
    }

    /** {@code true} for numeric literals ({@code 42}, {@code 1.5}, {@code -1}, {@code 1e5}). */
    private static boolean isNumericLiteral(String text) {
        if (text.isEmpty()) {
            return false;
        }
        int i = 0;
        if (text.charAt(0) == '+' || text.charAt(0) == '-') {
            i = 1;
        }
        if (i >= text.length() || !Character.isDigit(text.charAt(i))) {
            return false;
        }
        boolean dot = false;
        for (; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isDigit(c)) {
                continue;
            }
            if (c == '.' && !dot) {
                dot = true;
                continue;
            }
            return false;
        }
        return true;
    }

    /**
     * The index of the bracket at {@code open} that closes it, or {@code -1} when unbalanced.
     * Tracks all bracket kinds; the {@code >} of an arrow ({@code =>}) is not a closing
     * bracket, so it does not count.
     */
    private static int matchingClose(String text, int open) {
        int depth = 0;
        for (int i = open; i < text.length(); i++) {
            char c = text.charAt(i);
            if (OPEN_BRACKETS.contains(c)) {
                depth++;
            } else if (CLOSE_BRACKETS.contains(c) && !isArrowClose(text, i)) {
                depth--;
                if (depth == 0) {
                    return i + 1;   // one past the closing bracket
                }
            }
        }
        return -1;
    }

    /**
     * The index of the first {@code target} at bracket depth 0, or {@code -1}. The target
     * check comes before the depth update so that a bracket character itself (e.g. {@code <})
     * is found at the depth it opens.
     */
    private static int topLevelIndex(String text, char target) {
        int depth = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == target && depth == 0) {
                return i;
            }
            if (OPEN_BRACKETS.contains(c)) {
                depth++;
            } else if (CLOSE_BRACKETS.contains(c) && !isArrowClose(text, i)) {
                depth--;
            }
        }
        return -1;
    }

    /** Splits on top-level {@code |} and {@code &}; nested brackets stay together. */
    private static List<String> splitTopLevel(String text) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (OPEN_BRACKETS.contains(c)) {
                depth++;
            } else if (CLOSE_BRACKETS.contains(c) && !isArrowClose(text, i)) {
                depth--;
            } else if ((c == '|' || c == '&') && depth == 0) {
                parts.add(text.substring(start, i));
                start = i + 1;
            }
        }
        parts.add(text.substring(start));
        return parts;
    }

    /** Splits on top-level commas; nested brackets stay together. */
    private static List<String> splitTopLevelCommas(String text) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (OPEN_BRACKETS.contains(c)) {
                depth++;
            } else if (CLOSE_BRACKETS.contains(c) && !isArrowClose(text, i)) {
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
