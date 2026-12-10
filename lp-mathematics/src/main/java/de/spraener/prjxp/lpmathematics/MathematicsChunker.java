package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;

import java.io.File;
import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Chunks mathematical prose at its <em>proof structure</em> instead of a character window.
 *
 * <p>A textbook section is a unit only in the narrowest sense: the unit a reader cares about
 * is the statement, and the proof belongs to it. Splitting a proof from its statement is the
 * most reliable way to make a retriever hand an LLM a fragment it will silently complete.
 *
 * <p>Rules, first match wins:
 * <ol>
 *   <li>inside a display-math block — never break (a half formula is worthless);</li>
 *   <li>the hard size cap is exceeded — always break (safety valve for the embedding window);</li>
 *   <li>the line opens a proof — never break (the proof belongs to the statement above);</li>
 *   <li>the line opens any other statement marker — break;</li>
 *   <li>below the preferred minimum — never break (avoids fragments);</li>
 *   <li>the previous line is blank — break (a paragraph is the smallest reading unit).</li>
 * </ol>
 *
 * <p>Rules are purely structural: the chunker knows marker words and math fences, not a
 * subject. Nothing here is specific to analysis.
 *
 * <p>Parts are contiguous substrings of the file (each carries 1-based inclusive
 * {@code fromLine}/{@code toLine}) and share one chunk id, so {@code PxChunk.combine}
 * reconstructs the file losslessly.
 */
public class MathematicsChunker implements PxChunker {

    /** Metadata key: {@code theorem}, {@code proof}, {@code definition}, ... or {@code text}. */
    public static final String KIND = "mathematics.kind";
    /** Metadata key: the statement's number ("4.2"), inherited by its proof parts. */
    public static final String THEOREM_ID = "mathematics.theorem_id";

    public static final int DEFAULT_CHUNK_SIZE = 2_000;
    public static final int DEFAULT_MIN_CHUNK_SIZE = 800;

    /** Opt-in for Markdown: a pack claiming ".md" unseats the doc chunker for every project. */
    static final boolean CLAIM_MARKDOWN = Boolean.getBoolean("prjxp.lp.mathematics.markdown");

    private static final Pattern DISPLAY_BEGIN =
            Pattern.compile("^\\s*\\\\begin\\{(equation\\*?|align\\*?|displaymath|gather\\*?|multline\\*?)}");
    private static final Pattern DISPLAY_END =
            Pattern.compile("^\\s*\\\\end\\{(equation\\*?|align\\*?|displaymath|gather\\*?|multline\\*?)}");

    private static final String MARKER_WORDS =
            "Definition|Satz|Theorem|Lemma|Korollar|Corollary|Proposition|Beweis|Proof";
    private static final Pattern MARKER = Pattern.compile(
            "^\\s*(?:\\*\\*|\\\\textbf\\{)?\\s*(" + MARKER_WORDS + ")\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PROOF_MARKER = Pattern.compile(
            "^\\s*(?:\\*\\*|\\\\textbf\\{)?\\s*(?:Beweis|Proof)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern MARKER_ID = Pattern.compile(
            "^\\s*(?:\\*\\*|\\\\textbf\\{)?\\s*(?:" + MARKER_WORDS + ")"
                    + "\\s*\\(?\\s*([0-9]+(?:\\.[0-9]+)*)\\b", Pattern.CASE_INSENSITIVE);

    private static final int SNIFF_BYTES = 8_192;

    private final int chunkSize;
    private final int minChunkSize;

    public MathematicsChunker() {
        this(Integer.getInteger("prjxp.lp.mathematics.chunksize", DEFAULT_CHUNK_SIZE),
                Integer.getInteger("prjxp.lp.mathematics.minchunksize", DEFAULT_MIN_CHUNK_SIZE));
    }

    MathematicsChunker(int chunkSize, int minChunkSize) {
        this.chunkSize = Math.max(50, chunkSize);
        this.minChunkSize = Math.max(0, Math.min(minChunkSize, this.chunkSize));
    }

    public int getChunkSize() {
        return chunkSize;
    }

    public int getMinChunkSize() {
        return minChunkSize;
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".tex") || (CLAIM_MARKDOWN && name.endsWith(".md"));
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        try {
            String content = read(f);
            if (content.isEmpty()) {
                return Stream.of();
            }
            String sniff = content.substring(0, Math.min(SNIFF_BYTES, content.length()));
            if (sniff.indexOf('\0') >= 0) {
                return Stream.of();   // binary file — skip
            }
            return split(content, f).stream();
        } catch (IOException e) {
            return Stream.of();
        }
    }

    // ---- marker inspection (also used by tests) ----

    /**
     * True when the line opens a statement block: it starts a paragraph. A line that merely
     * <em>begins</em> with a marker word but continues a paragraph is a cross-reference
     * ("Nach Satz 1.2 existiert ..."), not a statement - breaking there cut real proofs in
     * half on the first corpus that used cross-references.
     */
    static boolean isBlockStart(String[] lines, int i) {
        return i == 0 || isBlank(lines[i - 1]);
    }

    /** True when the line opens a statement (Definition, Satz, Beweis, ...). */
    public boolean isMarkerLine(String line) {
        return line != null && MARKER.matcher(line).find();
    }

    /** True when the line opens a proof, which must stay with the statement above it. */
    public boolean isProofMarkerLine(String line) {
        return line != null && PROOF_MARKER.matcher(line).find();
    }

    // ---- splitting ----

    private List<PxChunk> split(String content, File f) {
        String[] lines = content.split("\n", -1);
        List<int[]> ranges = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int startLine = 1;
        boolean inDisplay = false;

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int appended = line.length() + (sb.length() > 0 ? 1 : 0);
            if (sb.length() > 0 && shouldBreakBefore(lines, i, sb.length(), appended, inDisplay)) {
                sb.append('\n');
                ranges.add(new int[]{startLine, i});
                sb.setLength(0);
                startLine = i + 1;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
            inDisplay = togglesDisplayMath(inDisplay, line);
        }
        if (sb.length() > 0) {
            ranges.add(new int[]{startLine, lines.length});
        }

        List<PxChunk> parts = new ArrayList<>();
        for (int[] range : ranges) {
            String partContent = joinLines(lines, range[0], range[1]);
            parts.add(createPart(partContent, range[0], range[1], parts.size(), f));
        }
        annotate(parts);
        int total = parts.size();
        for (PxChunk part : parts) {
            part.setTotal(total);
        }
        return parts;
    }

    private boolean shouldBreakBefore(String[] lines, int i, int currentLength, int appended,
                                      boolean inDisplay) {
        if (inDisplay) {
            return false;                                  // 1. never split a formula
        }
        if (currentLength + appended > chunkSize) {
            return true;                                   // 2. hard cap
        }
        String line = lines[i];
        if (isBlockStart(lines, i) && isProofMarkerLine(line)) {
            return false;                                  // 3. proof stays with its statement
        }
        if (isBlockStart(lines, i) && isMarkerLine(line)) {
            return true;                                   // 4. a statement is a unit
        }
        if (currentLength < minChunkSize) {
            return false;                                  // 5. no fragments
        }
        return isBlank(lines[i - 1]);                      // 6. paragraph boundary
    }

    /** {@code $$ … $$} on one line cancels out; an odd number of fences toggles the state. */
    static boolean togglesDisplayMath(boolean inDisplay, String line) {
        if (DISPLAY_BEGIN.matcher(line).find()) {
            return true;
        }
        if (DISPLAY_END.matcher(line).find()) {
            return false;
        }
        int fences = 0;
        for (int i = 0; i + 1 < line.length(); i++) {
            if (line.charAt(i) == '$' && line.charAt(i + 1) == '$') {
                fences++;
                i++;
            }
        }
        return fences % 2 == 0 ? inDisplay : !inDisplay;
    }

    private static String joinLines(String[] lines, int fromLine, int toLine) {
        StringBuilder sb = new StringBuilder();
        for (int i = fromLine - 1; i < toLine; i++) {
            sb.append(lines[i]);
            // Every line carries its trailing newline except the very last one of the file.
            if (i < lines.length - 1) {
                sb.append('\n');
            }
        }
        return sb.toString();
    }

    // ---- metadata ----

    /** Sets {@code kind}/{@code theorem_id} per part; a part without a number inherits the last one. */
    private static void annotate(List<PxChunk> parts) {
        String lastTheoremId = null;
        for (PxChunk part : parts) {
            String firstLine = firstNonBlankLine(part.getContent());
            String kind = kindOf(firstLine);
            Matcher id = MARKER_ID.matcher(firstLine == null ? "" : firstLine);
            String theoremId = id.find() ? id.group(1) : lastTheoremId;
            if (theoremId != null) {
                lastTheoremId = theoremId;
                part.getMetadata().put(THEOREM_ID, theoremId);
            }
            part.getMetadata().put(KIND, kind);
        }
    }

    private static String kindOf(String line) {
        if (line == null) {
            return "text";
        }
        Matcher matcher = MARKER.matcher(line);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : "text";
    }

    private static String firstNonBlankLine(String content) {
        for (String line : content.split("\n", -1)) {
            if (!line.isBlank()) {
                return line;
            }
        }
        return null;
    }

    // ---- chunk creation ----

    private PxChunk createPart(String content, int fromLine, int toLine, int part, File f) {
        return PxChunk.create(
                c -> c.setMimeType(MathematicsLanguagePack.MIME),
                // One id for every part of the file, like the generic text chunker, so the
                // parts can be recombined; the ":math" suffix keeps them apart from doc chunks.
                c -> c.setId(f.getAbsolutePath() + ":math"),
                c -> c.setFile(f.getAbsolutePath()),
                c -> c.setPart(part),
                c -> c.setContent(content),
                c -> c.setSize(content.length()),
                c -> c.setOverlap(0),
                c -> c.setFromLine("" + fromLine),
                c -> c.setToLine("" + toLine),
                c -> c.getMetadata().put(PxChunk.PXCHUNK_TYPE, PxChunk.TEXT_MARKER));
    }

    private static String read(File file) throws IOException {
        try {
            return Files.readString(file.toPath(), StandardCharsets.UTF_8);
        } catch (MalformedInputException notUtf8) {
            return Files.readString(file.toPath(), StandardCharsets.ISO_8859_1);
        }
    }

    private static boolean isBlank(String line) {
        return line == null || line.isBlank();
    }
}
