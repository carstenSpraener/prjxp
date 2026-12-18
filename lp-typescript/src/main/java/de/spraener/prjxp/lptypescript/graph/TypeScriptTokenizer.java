package de.spraener.prjxp.lptypescript.graph;

import java.util.ArrayList;
import java.util.List;

/**
 * Line-based masking of comments and string/template literals for the Phase-04 call scan.
 *
 * <p>Masking replaces the masked range with spaces: every masked line keeps its exact length
 * and the line count is unchanged, so line-based bookkeeping (member ranges, call-site line
 * numbers) stays valid.
 *
 * <p>Masked: {@code //} to end of line; {@code /* ... *&#47;} across lines (state);
 * {@code '...'} and {@code "..."} with {@code \} escapes (single line); template literals
 * {@code `...`} including {@code ${...}} interpolations, completely (calls inside
 * interpolations are deliberately not found — documented limitation).
 *
 * <p>Not masked: regex literals (a {@code /} character stays as-is — documented limitation).
 *
 * <p>This class is used <b>only</b> for call-site extraction. Chunk boundaries and chunk
 * contents are never derived from masked lines (the chunker keeps the original lines).
 */
public final class TypeScriptTokenizer {

    private TypeScriptTokenizer() {
    }

    /**
     * The masking state carried across lines: block comments and template literals may span
     * several lines, single-line strings never do.
     */
    public static final class MaskState {

        private enum Mode {
            CODE, BLOCK_COMMENT, TEMPLATE
        }

        private Mode mode = Mode.CODE;

        Mode mode() {
            return mode;
        }

        void setMode(Mode mode) {
            this.mode = mode;
        }
    }

    /**
     * Masks every line with a fresh state; the result has the same size as the input and
     * each line has the same length as its source line.
     */
    public static List<String> mask(List<String> lines) {
        MaskState state = new MaskState();
        List<String> result = new ArrayList<>(lines.size());
        for (String line : lines) {
            result.add(maskLine(line, state));
        }
        return result;
    }

    /**
     * Masks a single line in the context of the given state, updating the state for the
     * following lines. The result has the same length as the input.
     */
    public static String maskLine(String line, MaskState state) {
        char[] chars = line.toCharArray();
        int n = chars.length;
        int i = 0;
        while (i < n) {
            char c = chars[i];
            switch (state.mode()) {
                case BLOCK_COMMENT -> {
                    if (c == '*' && i + 1 < n && chars[i + 1] == '/') {
                        chars[i] = ' ';
                        chars[i + 1] = ' ';
                        state.setMode(MaskState.Mode.CODE);
                        i += 2;
                    } else {
                        chars[i] = ' ';
                        i++;
                    }
                }
                case TEMPLATE -> {
                    if (c == '\\' && i + 1 < n) {
                        chars[i] = ' ';
                        chars[i + 1] = ' ';
                        i += 2;
                    } else if (c == '`') {
                        chars[i] = ' ';
                        state.setMode(MaskState.Mode.CODE);
                        i++;
                    } else {
                        chars[i] = ' ';
                        i++;
                    }
                }
                case CODE -> {
                    if (c == '/' && i + 1 < n && chars[i + 1] == '/') {
                        for (int j = i; j < n; j++) {
                            chars[j] = ' ';
                        }
                        return new String(chars);
                    }
                    if (c == '/' && i + 1 < n && chars[i + 1] == '*') {
                        chars[i] = ' ';
                        chars[i + 1] = ' ';
                        state.setMode(MaskState.Mode.BLOCK_COMMENT);
                        i += 2;
                    } else if (c == '\'' || c == '"') {
                        char quote = c;
                        chars[i] = ' ';
                        i++;
                        while (i < n) {
                            char d = chars[i];
                            if (d == '\\' && i + 1 < n) {
                                chars[i] = ' ';
                                chars[i + 1] = ' ';
                                i += 2;
                                continue;
                            }
                            chars[i] = ' ';
                            if (d == quote) {
                                i++;
                                break;
                            }
                            i++;
                        }
                    } else if (c == '`') {
                        chars[i] = ' ';
                        state.setMode(MaskState.Mode.TEMPLATE);
                        i++;
                    } else {
                        i++;
                    }
                }
            }
        }
        return new String(chars);
    }
}
