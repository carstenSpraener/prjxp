package de.spraener.prjxp.lpcobol.syntax;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads COBOL sources in fixed and free format.
 *
 * <p>Rules:
 * <ul>
 *   <li>Tabs are expanded to spaces at 8-column tab stops before any column interpretation.</li>
 *   <li>Fixed format: columns 1-6 sequence area (ignored), column 7 indicator
 *       ({@code *} or {@code /} comment, {@code D}/{@code d} debug, {@code -} continuation,
 *       blank normal), columns 8-72 code area; columns 73+ are ignored for analysis
 *       but stay in {@code rawLines}.</li>
 *   <li>Free format: the whole line (after {@code *>} inline-comment stripping) is code;
 *       a line whose trimmed text starts with {@code *} is a comment.</li>
 *   <li>{@code *>} is stripped to end-of-line in both formats before other rules.</li>
 *   <li>A fixed-format continuation ({@code -}) appends its code area to the previous
 *       logical line without a separator and extends its {@code toLine}.</li>
 *   <li>{@code EXEC CICS|SQL|DLI ... END-EXEC} blocks are merged into one logical line
 *       (code areas joined with a single space).</li>
 *   <li>Comment lines never become logical lines; a file with no code yields an empty list.</li>
 * </ul>
 */
public final class CobolSourceReader {

    public static final int TAB_WIDTH = 8;

    /** Reads UTF-8, detects the format and returns the normalised logical code lines. */
    public CobolSource read(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] rawLines = content.split("\r\n|\r|\n", -1);
        CobolFormat format = detectFormat(rawLines);
        return new CobolSource(rawLines, format, buildLogicalLines(rawLines, format));
    }

    /**
     * Inspects non-blank lines; if at least 70 % have index 6 in
     * {@code {' ', '*', '/', '-', 'D', 'd'}} and a non-blank code area at index &ge; 7,
     * returns {@link CobolFormat#FIXED}; otherwise {@link CobolFormat#FREE}.
     * A line shorter than 7 characters never votes.
     */
    public static CobolFormat detectFormat(String[] rawLines) {
        int considered = 0;
        int fixedVotes = 0;
        for (String raw : rawLines) {
            String line = expandTabs(raw);
            if (line.trim().isEmpty()) {
                continue;
            }
            if (line.length() < 7) {
                continue; // never votes
            }
            considered++;
            char indicator = line.charAt(6);
            boolean indicatorOk = indicator == ' ' || indicator == '*' || indicator == '/'
                    || indicator == '-' || indicator == 'D' || indicator == 'd';
            boolean codeNonBlank = !line.substring(7).trim().isEmpty();
            if (indicatorOk && codeNonBlank) {
                fixedVotes++;
            }
        }
        if (considered == 0) {
            return CobolFormat.FREE;
        }
        return fixedVotes * 10 >= considered * 7 ? CobolFormat.FIXED : CobolFormat.FREE;
    }

    /** Expands tabs to spaces at {@value #TAB_WIDTH}-column tab stops. */
    public static String expandTabs(String line) {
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

    /**
     * Fixed-format code area for analysis: tabs expanded, columns 8-72
     * (index 7-71). Trailing blanks are preserved so that continuation
     * lines append with their Area-A indentation as separator.
     */
    public static String codeArea(String rawLine) {
        String line = expandTabs(rawLine);
        if (line.length() <= 7) {
            return "";
        }
        return line.substring(7, Math.min(72, line.length()));
    }

    /** True for a fixed-format {@code *}/{@code /} indicator line or a free-format line starting with {@code *} or {@code *>}. */
    public static boolean isCommentLine(String rawLine, CobolFormat format) {
        String line = expandTabs(rawLine);
        if (format == CobolFormat.FIXED) {
            return line.length() > 6 && (line.charAt(6) == '*' || line.charAt(6) == '/');
        }
        return line.trim().startsWith("*");
    }

    private static List<CobolLogicalLine> buildLogicalLines(String[] rawLines, CobolFormat format) {
        List<CobolLogicalLine> lines = new ArrayList<>();
        boolean previousWasCode = false;
        for (int i = 0; i < rawLines.length; i++) {
            String expanded = expandTabs(rawLines[i]);
            String code;
            boolean continuation;
            if (format == CobolFormat.FIXED) {
                char indicator = expanded.length() > 6 ? expanded.charAt(6) : ' ';
                if (indicator == '*' || indicator == '/') {
                    previousWasCode = false; // comment line
                    continue;
                }
                code = stripInlineComment(codeArea(expanded));
                continuation = indicator == '-';
            } else {
                code = stripInlineComment(expanded);
                if (code.trim().startsWith("*")) {
                    previousWasCode = false; // comment line (legacy tolerance)
                    continue;
                }
                continuation = false;
            }
            if (code.trim().isEmpty()) {
                previousWasCode = false; // blank line
                continue;
            }
            if (continuation && previousWasCode) {
                CobolLogicalLine prev = lines.get(lines.size() - 1);
                lines.set(lines.size() - 1,
                        new CobolLogicalLine(prev.fromLine(), i, prev.text() + code));
            } else {
                // a continuation with no previous code line is a normal line
                lines.add(new CobolLogicalLine(i, i, code));
            }
            previousWasCode = true;
        }
        return mergeExecBlocks(lines);
    }

    /** Strips {@code *>} to end-of-line. */
    private static String stripInlineComment(String text) {
        int pos = text.indexOf("*>");
        return pos < 0 ? text : text.substring(0, pos);
    }

    /** Merges {@code EXEC CICS|SQL|DLI ... END-EXEC} blocks into single logical lines. */
    private static List<CobolLogicalLine> mergeExecBlocks(List<CobolLogicalLine> lines) {
        List<CobolLogicalLine> result = new ArrayList<>(lines.size());
        int i = 0;
        while (i < lines.size()) {
            CobolLogicalLine line = lines.get(i);
            String trimmed = line.text().trim();
            if (isExecStart(trimmed) && !containsEndExec(trimmed)) {
                StringBuilder text = new StringBuilder(trimmed);
                int toLine = line.toLine();
                int j = i + 1;
                while (j < lines.size()) {
                    CobolLogicalLine next = lines.get(j);
                    String nextTrimmed = next.text().trim();
                    text.append(' ').append(nextTrimmed);
                    toLine = next.toLine();
                    j++;
                    if (containsEndExec(nextTrimmed)) {
                        break;
                    }
                }
                result.add(new CobolLogicalLine(line.fromLine(), toLine, text.toString()));
                i = j;
            } else {
                result.add(line);
                i++;
            }
        }
        return result;
    }

    private static boolean isExecStart(String trimmedText) {
        String upper = trimmedText.toUpperCase();
        return upper.startsWith("EXEC CICS") || upper.startsWith("EXEC SQL") || upper.startsWith("EXEC DLI");
    }

    private static boolean containsEndExec(String trimmedText) {
        return trimmedText.toUpperCase().contains("END-EXEC");
    }
}
