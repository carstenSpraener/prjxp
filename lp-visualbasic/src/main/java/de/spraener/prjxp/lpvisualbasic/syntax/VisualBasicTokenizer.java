package de.spraener.prjxp.lpvisualbasic.syntax;

import java.util.ArrayList;
import java.util.List;

/**
 * Line-level tokenization helpers for Visual Basic source.
 *
 * <p>Rules: {@code '} starts a comment outside strings; {@code ""} inside a string is an escaped
 * quote; a trailing {@code _} (optionally followed by a comment/whitespace) continues onto the next
 * physical line; {@code Rem} at the start of a trimmed line is a comment.
 */
public final class VisualBasicTokenizer {

    private VisualBasicTokenizer() {
    }

    /**
     * Removes comment and string contents; keeps character offsets so columns stay stable.
     * The comment marker ({@code '}) and the string quotes are kept, their contents become spaces.
     */
    public static String maskCode(String line) {
        char[] chars = line.toCharArray();
        int n = chars.length;

        int first = 0;
        while (first < n && Character.isWhitespace(chars[first])) {
            first++;
        }
        if (first + 3 <= n && isRemKeyword(chars, first)) {
            for (int k = first + 3; k < n; k++) {
                chars[k] = ' ';
            }
            return new String(chars);
        }

        boolean inString = false;
        boolean inComment = false;
        for (int k = 0; k < n; k++) {
            char c = chars[k];
            if (inComment) {
                chars[k] = ' ';
            } else if (inString) {
                if (c == '"') {
                    inString = false;   // a following '"' re-opens the string ("" escape)
                } else {
                    chars[k] = ' ';
                }
            } else if (c == '"') {
                inString = true;
            } else if (c == '\'') {
                inComment = true;
            }
        }
        return new String(chars);
    }

    private static boolean isRemKeyword(char[] chars, int at) {
        if (!(chars[at] == 'R' || chars[at] == 'r')
                || !(chars[at + 1] == 'e' || chars[at + 1] == 'E')
                || !(chars[at + 2] == 'm' || chars[at + 2] == 'M')) {
            return false;
        }
        return at + 3 == chars.length || !isWordChar(chars[at + 3]);
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /**
     * Joins {@code _}-continued lines; {@code result.get(i)} is the logical line starting at
     * physical line {@code i}, or the empty string when line {@code i} continues the previous line.
     *
     * <p>The logical line content is the masked (comment/string-free) text; continuation parts are
     * joined with a single space and the trailing {@code _} marker is dropped.
     */
    public static List<String> logicalLines(List<String> physicalLines) {
        List<String> masked = new ArrayList<>(physicalLines.size());
        for (String line : physicalLines) {
            masked.add(maskCode(line));
        }

        List<String> result = new ArrayList<>(physicalLines.size());
        int i = 0;
        while (i < masked.size()) {
            String logical = codePart(masked.get(i));
            int j = i;
            while (continues(masked.get(j)) && j + 1 < masked.size()) {
                logical = stripContinuation(logical) + " " + codePart(masked.get(j + 1));
                j++;
            }
            result.add(logical.trim());
            for (int k = i + 1; k <= j; k++) {
                result.add("");
            }
            i = j + 1;
        }
        return result;
    }

    /**
     * The code part of a masked line: the trailing comment (from the first {@code '}) is dropped.
     * In a masked line a {@code '} can only be a comment marker, so this is unambiguous.
     */
    private static String codePart(String maskedLine) {
        String trimmed = maskedLine.trim();
        int commentAt = trimmed.indexOf('\'');
        if (commentAt >= 0) {
            trimmed = trimmed.substring(0, commentAt);
        }
        return trimmed.trim();
    }

    private static boolean continues(String maskedLine) {
        return codePart(maskedLine).endsWith("_");
    }

    private static String stripContinuation(String logical) {
        String trimmed = codePart(logical);
        return trimmed.endsWith("_") ? trimmed.substring(0, trimmed.length() - 1).trim() : trimmed;
    }

    /**
     * Splits a logical line at {@code :} outside strings/comments.
     *
     * <p>The line is masked first, so every remaining colon is a statement separator;
     * empty statements are dropped.
     */
    public static List<String> statements(String logicalLine) {
        String masked = maskCode(logicalLine);
        List<String> result = new ArrayList<>();
        int start = 0;
        for (int i = 0; i < masked.length(); i++) {
            if (masked.charAt(i) == ':') {
                addStatement(result, masked, start, i);
                start = i + 1;
            }
        }
        addStatement(result, masked, start, masked.length());
        return result;
    }

    private static void addStatement(List<String> result, String masked, int from, int to) {
        String statement = masked.substring(from, to).trim();
        if (!statement.isEmpty()) {
            result.add(statement);
        }
    }
}
