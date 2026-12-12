package de.spraener.prjxp.lpjcl.syntax;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reads a JCL file into a {@link JclSource}: the raw lines (unchanged) and the logical
 * statements.
 *
 * <p>Line classification:
 * <ul>
 *   <li>a line starting with {@code //*} is a comment (not a statement);</li>
 *   <li>a line that does not start with {@code //} is SYSIN payload (not a statement);</li>
 *   <li>a {@code //} line whose third character is a blank is a <em>continuation</em> of the
 *       previous statement (its trimmed remainder is appended to the operands and the
 *       statement's {@code toLine} is extended), <em>unless</em> its first token is an
 *       {@link #OPERATIONS} keyword — then it is a new label-less statement
 *       (e.g. {@code // EXEC PGM=X}, {@code // PROC});</li>
 *   <li>otherwise it is a new statement: {@code //<label> <operation> <operands>}.</li>
 * </ul>
 *
 * <p>A continuation with no previous statement is treated as a new label-less statement.
 */
public final class JclSourceReader {

    /**
     * The JCL operation keywords. A {@code //} line whose first token is one of these is a
     * new label-less statement rather than a continuation.
     */
    public static final Set<String> OPERATIONS = Set.of(
            "JOB", "EXEC", "DD", "PROC", "PEND", "SET", "INCLUDE", "JCLLIB", "IF", "THEN",
            "ELSE", "ENDIF", "OUTPUT", "EXPORT", "COMMENT", "NULL");

    public JclSource read(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] rawLines = stripTrailingEmpty(content.split("\r\n|\r|\n", -1));
        List<JclStatement> statements = new ArrayList<>();
        for (int i = 0; i < rawLines.length; i++) {
            String line = rawLines[i];
            if (line.startsWith("//*")) {
                continue; // comment
            }
            if (!line.startsWith("//")) {
                continue; // SYSIN payload
            }
            if (isContinuationCandidate(line)) {
                String firstToken = firstToken(line);
                if (firstToken != null && OPERATIONS.contains(firstToken.toUpperCase(Locale.ROOT))) {
                    statements.add(labelless(line, i)); // new label-less statement
                } else if (!statements.isEmpty()) {
                    JclStatement prev = statements.get(statements.size() - 1);
                    statements.set(statements.size() - 1, new JclStatement(
                            prev.label(), prev.operation(),
                            prev.operands() + " " + line.substring(2).trim(),
                            prev.fromLine(), i)); // continuation
                } else {
                    statements.add(labelless(line, i)); // continuation with no previous statement
                }
            } else {
                statements.add(labeled(line, i));
            }
        }
        return new JclSource(rawLines, statements);
    }

    /** A {@code //} line whose third character is a blank. */
    private static boolean isContinuationCandidate(String line) {
        return line.length() >= 3 && Character.isWhitespace(line.charAt(2));
    }

    /** The first token after {@code //}, or {@code null} when nothing follows. */
    private static String firstToken(String line) {
        String rest = line.substring(2).trim();
        if (rest.isEmpty()) {
            return null;
        }
        int blank = firstWhitespace(rest);
        return blank < 0 ? rest : rest.substring(0, blank);
    }

    /** A label-less statement: {@code // <operation> <operands>} (the label is empty). */
    private static JclStatement labelless(String line, int lineIndex) {
        String rest = line.substring(2).trim();
        int blank = firstWhitespace(rest);
        String operation;
        String operands;
        if (blank < 0) {
            operation = rest.toUpperCase(Locale.ROOT);
            operands = "";
        } else {
            operation = rest.substring(0, blank).trim().toUpperCase(Locale.ROOT);
            operands = rest.substring(blank + 1).trim();
        }
        return new JclStatement("", operation, operands, lineIndex, lineIndex);
    }

    /** A labeled statement: {@code //<label> <operation> <operands>}. */
    private static JclStatement labeled(String line, int lineIndex) {
        String rest = line.substring(2);
        int firstBlank = firstWhitespace(rest);
        String label;
        String operation;
        String operands;
        if (firstBlank < 0) {
            label = rest.trim();
            operation = "";
            operands = "";
        } else {
            label = rest.substring(0, firstBlank).trim();
            String afterLabel = rest.substring(firstBlank + 1).trim();
            int secondBlank = firstWhitespace(afterLabel);
            if (secondBlank < 0) {
                operation = afterLabel.toUpperCase(Locale.ROOT);
                operands = "";
            } else {
                operation = afterLabel.substring(0, secondBlank).trim().toUpperCase(Locale.ROOT);
                operands = afterLabel.substring(secondBlank + 1).trim();
            }
        }
        return new JclStatement(label, operation, operands, lineIndex, lineIndex);
    }

    private static int firstWhitespace(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isWhitespace(s.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /**
     * The reader splits with {@code -1}, so a file ending in a line break yields a trailing
     * empty element. It is dropped so that line ranges (and the stored 1-based {@code toLine})
     * refer to real file lines only.
     */
    public static String[] stripTrailingEmpty(String[] rawLines) {
        if (rawLines.length > 0 && rawLines[rawLines.length - 1].isEmpty()) {
            return Arrays.copyOf(rawLines, rawLines.length - 1);
        }
        return rawLines;
    }
}
