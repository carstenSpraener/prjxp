package de.spraener.prjxp.lpvisualbasic.graph;

import java.util.ArrayList;
import java.util.List;

/**
 * A normalised view of a raw Visual Basic type text as it appears in source
 * ({@code Inherits}, {@code Implements}, field/parameter/return type clauses).
 *
 * <p>The raw texts are scanner output, e.g. {@code BaseService}, {@code My.Ns.ILoader},
 * {@code List(Of Customer)}, {@code Customer()}, {@code New Customer}, {@code Integer?}.
 *
 * @param simpleName  the type name without namespace prefix, generic arguments and array
 *                    markers, or {@code null} when the raw text is blank
 * @param genericArgs the raw texts of the {@code (Of ...)} arguments, in declaration order
 * @param isArray     {@code true} when the text carries a trailing {@code ()} / {@code (,)}
 */
public record VisualBasicTypeRef(String simpleName, List<String> genericArgs, boolean isArray) {

    /**
     * Parses a raw source type text; never throws.
     *
     * <p>Applied in order on the trimmed text: strip a leading {@code New } keyword, strip a
     * trailing {@code ?} (nullable), detect a trailing {@code ()}/{@code (,)} (array), detect a
     * trailing {@code (Of A, B)} (generic arguments, nested allowed), cut the simple name at the
     * last {@code .}. Blank input yields a ref with {@code simpleName == null}.
     */
    public static VisualBasicTypeRef parse(String rawTypeText) {
        if (rawTypeText == null) {
            return new VisualBasicTypeRef(null, List.of(), false);
        }
        String text = rawTypeText.trim();

        // 1. leading "New " (field initializer form: Private x As New Customer)
        if (startsWithKeyword(text, "New")) {
            text = text.substring(3).trim();
        }

        // 2. trailing "?" (nullable: Integer?)
        if (text.endsWith("?")) {
            text = text.substring(0, text.length() - 1).trim();
        }

        // 3. trailing "()" / "(,)" -> array
        boolean isArray = false;
        int open = matchingOpenParen(text);
        if (open >= 0 && isParensWithNoArguments(text, open)) {
            isArray = true;
            text = text.substring(0, open).trim();
        }

        // 4. trailing "(Of A, B)" -> generic arguments (case-insensitive, nested allowed)
        List<String> genericArgs = List.of();
        open = matchingOpenParen(text);
        if (open >= 0) {
            String inside = text.substring(open + 1, text.length() - 1);
            if (startsWithKeyword(inside, "Of")) {
                genericArgs = splitTopLevel(inside.substring(2));
                text = text.substring(0, open).trim();
            }
        }

        // 5. namespace prefix is irrelevant: cut at the last dot
        int dot = text.lastIndexOf('.');
        if (dot >= 0) {
            text = text.substring(dot + 1);
        }
        text = text.trim();

        // 6. blank input
        String simpleName = text.isEmpty() ? null : text;
        return new VisualBasicTypeRef(simpleName, List.copyOf(genericArgs), isArray);
    }

    /** {@code true} when {@code text} starts with the keyword followed by whitespace or end. */
    private static boolean startsWithKeyword(String text, String keyword) {
        if (text.length() < keyword.length() || !text.regionMatches(true, 0, keyword, 0, keyword.length())) {
            return false;
        }
        return text.length() == keyword.length() || Character.isWhitespace(text.charAt(keyword.length()));
    }

    /**
     * The index of the {@code (} matching the trailing {@code )} of {@code text}, or {@code -1}
     * when the text does not end in a balanced pair of parentheses.
     */
    private static int matchingOpenParen(String text) {
        if (!text.endsWith(")")) {
            return -1;
        }
        int depth = 0;
        for (int i = text.length() - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == ')') {
                depth++;
            } else if (c == '(') {
                depth--;
                if (depth == 0) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** {@code true} when the parens at {@code open} contain only whitespace and commas. */
    private static boolean isParensWithNoArguments(String text, int open) {
        String inside = text.substring(open + 1, text.length() - 1);
        for (char c : inside.toCharArray()) {
            if (!Character.isWhitespace(c) && c != ',') {
                return false;
            }
        }
        return true;
    }

    /** Splits a generic-argument list on top-level commas; nested parens stay together. */
    private static List<String> splitTopLevel(String args) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < args.length(); i++) {
            char c = args.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                result.add(args.substring(start, i).trim());
                start = i + 1;
            }
        }
        String last = args.substring(start).trim();
        if (!last.isEmpty()) {
            result.add(last);
        }
        return result;
    }
}
