package de.spraener.prjxp.lpmathematics;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;

import java.io.File;
import java.io.IOException;
import java.nio.charset.MalformedInputException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /**
     * LaTeX theorem environments. A textbook declares statements as environments; the visible
     * word ("Theorem 3.1") does not exist in the source at all, so a prose-marker chunker finds
     * nothing and silently degrades to paragraph splitting.
     */
    private static final Pattern ENV_BEGIN =
            Pattern.compile("^\\s*\\\\begin\\{([a-zA-Z]+)}");
    /** Env name -> kind. Statements that own a chunk. */
    private static final Map<String, String> MAJOR_ENVS = Map.ofEntries(
            Map.entry("thm", "theorem"), Map.entry("theorem", "theorem"),
            Map.entry("defn", "definition"), Map.entry("definition", "definition"),
            Map.entry("lemma", "lemma"),
            Map.entry("prop", "proposition"), Map.entry("proposition", "proposition"),
            Map.entry("cor", "corollary"), Map.entry("corollary", "corollary"));
    /**
     * Envs that only break once the part is large enough. Examples, exercises and remarks are
     * short and numerous (one textbook has 800 exercises); breaking at every one would shred
     * the corpus into fragments.
     */
    private static final Map<String, String> SOFT_ENVS = Map.of(
            "example", "example",
            "exercise", "exercise",
            "remark", "remark");
    private static final Set<String> PROOF_ENVS = Set.of("proof");
    /** {@code \label{thm:arch}} — the only stable identifier, numbering is generated at compile time. */
    private static final Pattern LABEL = Pattern.compile("\\\\label\\{([^}]+)}");
    /** A completed proof ends the unit: what follows is not part of the statement. */
    private static final Pattern PROOF_END = Pattern.compile("\\\\end\\{proof}");
    /** Sectioning commands end the current unit: prose after a new section is not commentary. */
    private static final Pattern SECTIONING =
            Pattern.compile("^\\s*\\\\(chapter|section|subsection|subsubsection)\\*?\\{");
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

    /** True when the line opens a statement, as an environment or as a prose marker. */
    public boolean isMarkerLine(String line) {
        if (line == null) {
            return false;
        }
        String env = envName(line);
        if (env != null) {
            return MAJOR_ENVS.containsKey(env) || SOFT_ENVS.containsKey(env) || PROOF_ENVS.contains(env);
        }
        return MARKER.matcher(line).find();
    }

    /** True when the line opens a proof, which must stay with the statement above it. */
    public boolean isProofMarkerLine(String line) {
        if (line == null) {
            return false;
        }
        String env = envName(line);
        if (env != null) {
            return PROOF_ENVS.contains(env);
        }
        return PROOF_MARKER.matcher(line).find();
    }

    /** The environment name of a {@code \begin{...}} line, or null. */
    private static String envName(String line) {
        Matcher matcher = ENV_BEGIN.matcher(line);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : null;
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
        } else if (!ranges.isEmpty()) {
            // Trailing blank lines carry no content of their own (an empty buffer is not a
            // part), but they are part of the file. Keep them with the last part so the file
            // still recombines byte-identically - one real textbook ends with three newlines.
            ranges.get(ranges.size() - 1)[1] = lines.length;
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
            part.setId(unitId(f, part));
        }
        return parts;
    }

    private boolean shouldBreakBefore(String[] lines, int i, int currentLength, int appended,
                                      boolean inDisplay) {
        if (inDisplay) {
            return false;                                  // 1. never split a formula
        }
        if (isSectioning(lines[i])) {
            return true;                                   // 1b. a new section owns what follows
        }
        if (currentLength + appended > chunkSize) {
            return true;                                   // 2. hard cap
        }
        String line = lines[i];
        String env = envName(line);
        boolean blockStart = isBlockStart(lines, i);

        // A \begin{...} is unambiguous structure; a prose marker word is not (it may be a
        // cross-reference like "Nach Satz 1.2 existiert ..."), so only the latter needs a
        // paragraph start to count.
        if (env != null ? PROOF_ENVS.contains(env) : blockStart && isProofMarkerLine(line)) {
            return false;                                  // 3. proof stays with its statement
        }
        if (env != null) {
            if (MAJOR_ENVS.containsKey(env)) {
                return true;                               // 4a. a statement owns a chunk
            }
            if (SOFT_ENVS.containsKey(env) && currentLength >= minChunkSize) {
                return true;                               // 4b. examples/exercises: only if large
            }
        } else if (blockStart && isMarkerLine(line)) {
            return true;                                   // 4c. a prose statement owns a chunk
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

    /**
     * Sets {@code kind}/{@code theorem_id} per part.
     *
     * <p>Membership is decided by <b>structure, not neighbourhood</b>: a part belongs to the
     * innermost statement environment that is still open when it starts. Environments are
     * tracked per line, because a statement may begin in the middle of a part (the preceding
     * {@code \end{myfigureht}} is the first line, {@code \begin{example}} follows) - and that
     * statement still owns everything up to its {@code \end{...}}.
     *
     * <p>Membership is <b>linear</b>: a part belongs to the last statement that opened before
     * it, and a new statement starts a new unit. No stack, no environment matching - a proof
     * therefore stays with its theorem, commentary stays with the statement it comments on,
     * and a chapter's leading text belongs to nothing.
     *
     * <p>Invariant: <b>chunk ids partition the file.</b> Two disjoint regions never share an
     * id, and one statement's parts all share one. The reader
     * ({@code ReaderSupport.combineUnits}) groups by id to rebuild the file, so an id covering
     * two regions silently reorders and drops text. A statement without a {@code \label}
     * therefore gets a synthetic {@code <kind>@<line>} - it must not borrow the label of the
     * statement before it, which is how six chunks from two sections once shared one id.
     *
     * <p>A label only identifies a unit where a statement actually <em>opens</em>. A label in a
     * figure caption ({@code \caption{...\label{figratseq}}}) names the figure, not a theorem.
     */
    private static void annotate(List<PxChunk> parts) {
        Map<String, String> kindById = new HashMap<>();
        String currentId = null;

        for (PxChunk part : parts) {
            String content = part.getContent();
            String firstLine = firstNonBlankLine(content);
            String ownKind = kindOf(firstLine);
            boolean marked = !"text".equals(ownKind);

            // A new chapter/section is a new context: the prose that follows does not belong to
            // the statement before it. Without this, linear chaining glued whole sections onto
            // the last statement (17 % of the units held 42 % of the text).
            if (isSectioning(firstLine)) {
                currentId = null;
            }
            if (startsStatement(firstLine)) {
                String id = idOf(firstLine);
                currentId = id != null ? id : ownKind + "@" + part.getFromLine();
                kindById.putIfAbsent(currentId, ownKind);
            }

            String kind = marked ? ownKind
                    : (currentId == null ? "text" : kindById.getOrDefault(currentId, "text"));
            String theoremId = currentId;
            if (theoremId != null) {
                part.getMetadata().put(THEOREM_ID, theoremId);
                kindById.putIfAbsent(theoremId, kind);
            }
            part.getMetadata().put(KIND, kind);

            // A statement owns its proof and the commentary leading up to it, but not the prose
            // after the proof has ended. Without this, everything up to the next statement or
            // section was glued on - the definition of e ended up 140 lines deep inside the
            // proposition about the exponential.
            if (PROOF_END.matcher(content).find()) {
                currentId = null;
            }
        }
    }

    /** {@code \section{...}}, {@code \subsection{...}} and friends start a new context. */
    private static boolean isSectioning(String line) {
        return line != null && SECTIONING.matcher(line).find();
    }

    /**
     * Whether this line opens a <em>statement</em> (theorem, definition, example, prose marker) —
     * as opposed to a proof, which belongs to the statement before it and must not acquire an
     * identity of its own.
     */
    private static boolean startsStatement(String line) {
        if (line == null) {
            return false;
        }
        String env = envName(line);
        if (env != null) {
            return MAJOR_ENVS.containsKey(env) || SOFT_ENVS.containsKey(env);
        }
        return MARKER.matcher(line).find();
    }

    /** The statement kind: env name mapped, prose marker lower-cased, else {@code text}. */
    private static String kindOf(String line) {
        if (line == null) {
            return "text";
        }
        String env = envName(line);
        if (env != null) {
            String mapped = MAJOR_ENVS.get(env);
            if (mapped == null) {
                mapped = SOFT_ENVS.get(env);
            }
            if (mapped == null) {
                mapped = PROOF_ENVS.contains(env) ? "proof" : "text";
            }
            return mapped;
        }
        Matcher matcher = MARKER.matcher(line);
        return matcher.find() ? matcher.group(1).toLowerCase(Locale.ROOT) : "text";
    }

    private static boolean isProofOpening(String line) {
        if (line == null) {
            return false;
        }
        String env = envName(line);
        return env != null ? PROOF_ENVS.contains(env) : PROOF_MARKER.matcher(line).find();
    }

    /**
     * The statement identifier. LaTeX numbers statements at compile time, so a {@code .tex}
     * corpus contains no "Theorem 4.2" — {@code \label{thm:arch}} is the only stable handle.
     * Prose sources carry the number inline instead.
     */
    private static String idOf(String line) {
        if (line == null) {
            return null;
        }
        Matcher label = LABEL.matcher(line);
        if (label.find()) {
            return label.group(1);
        }
        Matcher id = MARKER_ID.matcher(line);
        return id.find() ? id.group(1) : null;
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

    /**
     * The chunk id identifies the <em>statement</em>, not the file: {@code <file>#<label>}.
     * All parts of one statement share it, so {@code PxChunk.combine} reassembles exactly that
     * statement, and the retrieval pointer addresses a theorem instead of a whole chapter.
     * Without this, every part of a file shares one id, the pointer layer collapses the hits to
     * the file and the statement chunking is invisible at retrieval time.
     */
    private static String unitId(File f, PxChunk part) {
        String unit = part.getMetadata().get(THEOREM_ID);
        if (unit == null || unit.isBlank()) {
            unit = "p" + part.getPart();   // no statement here (chapter intro, commentary)
        }
        return f.getAbsolutePath() + "#" + unit;
    }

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
