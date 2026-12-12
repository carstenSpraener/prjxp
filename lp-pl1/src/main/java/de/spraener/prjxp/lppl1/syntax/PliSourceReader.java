package de.spraener.prjxp.lppl1.syntax;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads a PL/I source file into a {@link PliSource}.
 *
 * <p>Rules:
 * <ul>
 *   <li>UTF-8 lines are read unchanged into {@code rawLines}; tabs are expanded at
 *       8-column stops for analysis only.</li>
 *   <li>C-style block comments (delimited by a slash-asterisk and an asterisk-slash) are
 *       removed before statement splitting and may span lines. Removed comment text is replaced
 *       by a single space, never by a newline, so line ranges stay intact.</li>
 *   <li>A line whose first character is {@code *} is a comment (the PL/I column-1 convention),
 *       <em>except</em> a line starting with {@code *PROCESS} (case-insensitive), which is a
 *       compiler directive and becomes a statement.</li>
 *   <li>Statements accumulate text until a {@code ;} outside a quoted string
 *       ({@code '…'}/{@code "…"}; a doubled quote inside a string is an escape). Each statement
 *       records the physical {@code fromLine} of its first contributing character and the
 *       {@code toLine} of the {@code ;}. Text is trimmed and internal whitespace is collapsed
 *       to single spaces.</li>
 *   <li>A {@code *PROCESS} line and a {@code %…} preprocessor line ({@code %INCLUDE},
 *       {@code %DCL}, …) is a statement on its own; {@code %INCLUDE} still ends with
 *       {@code ;}, {@code *PROCESS} ends at the line end.</li>
 *   <li>A trailing unterminated statement at EOF becomes a statement whose {@code toLine} is
 *       its last contributing line.</li>
 *   <li>A file with no statements yields an empty list (never {@code null}).</li>
 * </ul>
 */
public final class PliSourceReader {

    public static final int TAB_WIDTH = 8;

    /** Reads the file as UTF-8 and returns the raw lines plus the logical statements. */
    public PliSource read(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] rawLines = content.split("\r\n|\r|\n", -1);
        return new PliSource(rawLines, buildStatements(rawLines));
    }

    /**
     * The reader splits with {@code -1}, so a file ending in a line break yields a trailing
     * empty element. It is dropped so that line ranges (and the stored 1-based {@code toLine})
     * refer to real file lines only. Idempotent.
     */
    public static String[] stripTrailingEmpty(String[] rawLines) {
        if (rawLines.length > 0 && rawLines[rawLines.length - 1].isEmpty()) {
            return java.util.Arrays.copyOf(rawLines, rawLines.length - 1);
        }
        return rawLines;
    }

    // ------------------------------------------------------------------ statements

    private static List<PliStatement> buildStatements(String[] rawLines) {
        String[] analysis = removeBlockComments(rawLines);
        List<PliStatement> statements = new ArrayList<>();

        StringBuilder acc = new StringBuilder();
        int accFrom = -1;
        int accTo = -1;
        boolean[] inString = {false};
        char[] quote = {0};

        for (int i = 0; i < analysis.length; i++) {
            String line = expandTabs(analysis[i]);
            String trimmed = line.trim();

            if (isDirective(line, trimmed)) {
                flush(acc, accFrom, accTo, statements);
                acc.setLength(0);
                accFrom = -1;
                accTo = -1;
                inString[0] = false;
                quote[0] = 0;
                statements.add(new PliStatement(trimmed, i, i));
                continue;
            }

            if (trimmed.isEmpty()) {
                continue; // a blank (or fully commented) line contributes nothing
            }

            if (accFrom < 0) {
                accFrom = i; // first contributing line
            }
            accTo = i;
            if (acc.length() > 0) {
                acc.append(' ');
            }
            acc.append(line);

            if (findSemicolon(line, inString, quote) >= 0) {
                statements.add(new PliStatement(collapse(acc), accFrom, i));
                acc.setLength(0);
                accFrom = -1;
                accTo = -1;
                inString[0] = false;
                quote[0] = 0;
            }
        }

        // a trailing unterminated statement becomes a statement at EOF
        flush(acc, accFrom, accTo, statements);
        return statements;
    }

    private static void flush(StringBuilder acc, int accFrom, int accTo, List<PliStatement> out) {
        if (accFrom >= 0 && !acc.toString().trim().isEmpty()) {
            out.add(new PliStatement(collapse(acc), accFrom, accTo));
        }
    }

    /**
     * Removes C-style block comments (which may span lines), replacing each removed character
     * by a single space so that line structure and column-1 detection stay intact.
     */
    static String[] removeBlockComments(String[] rawLines) {
        String[] result = new String[rawLines.length];
        boolean inBlock = false;
        for (int i = 0; i < rawLines.length; i++) {
            String line = expandTabs(rawLines[i]);
            StringBuilder sb = new StringBuilder(line.length());
            for (int c = 0; c < line.length(); c++) {
                char ch = line.charAt(c);
                if (inBlock) {
                    if (ch == '*' && c + 1 < line.length() && line.charAt(c + 1) == '/') {
                        inBlock = false;
                        sb.append("  "); // the closing */ becomes two spaces
                        c++;
                    } else {
                        sb.append(' ');
                    }
                } else {
                    if (ch == '/' && c + 1 < line.length() && line.charAt(c + 1) == '*') {
                        inBlock = true;
                        sb.append("  "); // the opening /* becomes two spaces
                        c++;
                    } else {
                        sb.append(ch);
                    }
                }
            }
            // a column-1 '*' line (that is not a *PROCESS directive) is a whole-line comment
            String t = sb.toString();
            if (t.length() > 0 && t.charAt(0) == '*' && !isProcessDirective(t)) {
                sb.setLength(0);
                sb.append(' ');
            }
            result[i] = sb.toString();
        }
        return result;
    }

    /** True for a {@code *PROCESS} compiler directive (case-insensitive). */
    static boolean isProcessDirective(String line) {
        String t = line.trim();
        return t.length() >= 8 && t.regionMatches(true, 0, "*PROCESS", 0, 8);
    }

    /**
     * True for a directive line: a {@code *PROCESS} line or a line whose first non-blank
     * character is {@code %} (a preprocessor line such as {@code %INCLUDE}).
     */
    static boolean isDirective(String line, String trimmed) {
        if (trimmed.isEmpty()) {
            return false;
        }
        if (line.length() > 0 && line.charAt(0) == '*') {
            return isProcessDirective(line);
        }
        return trimmed.charAt(0) == '%';
    }

    /**
     * Scans {@code line} for the first {@code ;} outside a quoted string, updating the
     * cross-line string state. Returns the index of the {@code ;} or {@code -1}.
     */
    private static int findSemicolon(String line, boolean[] inString, char[] quote) {
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (inString[0]) {
                if (c == quote[0]) {
                    if (i + 1 < line.length() && line.charAt(i + 1) == quote[0]) {
                        i++; // doubled quote: an escape, the string continues
                    } else {
                        inString[0] = false;
                    }
                }
            } else if (c == '\'' || c == '"') {
                inString[0] = true;
                quote[0] = c;
            } else if (c == ';') {
                return i;
            }
        }
        return -1;
    }

    /** Collapses internal whitespace runs to single spaces and trims. */
    static String collapse(CharSequence text) {
        StringBuilder sb = new StringBuilder(text.length());
        boolean lastSpace = true; // leading whitespace is trimmed
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                if (!lastSpace && sb.length() > 0) {
                    sb.append(' ');
                }
                lastSpace = true;
            } else {
                sb.append(c);
                lastSpace = false;
            }
        }
        if (sb.length() > 0 && sb.charAt(sb.length() - 1) == ' ') {
            sb.setLength(sb.length() - 1); // trailing whitespace is trimmed
        }
        return sb.toString();
    }

    /** Expands tabs to spaces at {@value #TAB_WIDTH}-column tab stops. */
    static String expandTabs(String line) {
        if (line.indexOf('\t') < 0) {
            return line;
        }
        StringBuilder sb = new StringBuilder(line.length() + 8);
        int col = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '\t') {
                int pad = TAB_WIDTH - (col % TAB_WIDTH);
                for (int p = 0; p < pad; p++) {
                    sb.append(' ');
                }
                col += pad;
            } else {
                sb.append(c);
                col++;
            }
        }
        return sb.toString();
    }
}
