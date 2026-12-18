package de.spraener.prjxp.chuno;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Language-agnostic <em>fallback</em> chunker for (textual) files that no specific
 * {@link PxChunker} handles: splits the content into retrieval-sized parts of at most
 * {@code prjxp.text.chunksize} characters (default {@value #DEFAULT_CHUNK_SIZE}), mime
 * {@value #MIME}, metadata marker {@link PxChunk#PXCHUNK_TYPE}={@link PxChunk#TEXT_MARKER}.
 * <p>
 * Unlike {@link FullTextChunker} (gated per project via {@code fulltext}, mime
 * {@code file/text}, marker {@link PxChunk#FULLTEXT_MARKER} — a lossless copy that only
 * serves {@code readFile} and is excluded from search), this chunker produces
 * <em>searchable</em> chunks: it carries the {@link PxChunk#TEXT_MARKER} (not
 * {@link PxChunk#FULLTEXT_MARKER}), so it is <b>not</b> excluded by the
 * {@code != FULLTEXT} filter in the search services.
 * <p>
 * <b>Why smaller parts:</b> an embedding of a 20k-character part averages over thousands of
 * tokens; every query lands in a narrow cosine band and the ranking loses focus. The parts are
 * therefore bounded by {@code prjxp.text.chunksize} and only closed early at a
 * {@code prjxp.text.minchunksize} boundary, so a part is a meaningful retrieval unit — not an
 * archival block. Both values are configuration, not corpus knowledge: the right size depends on
 * the embedding model, never on a particular documentation project.
 * <p>
 * <b>Structure over content:</b> breaks are chosen from the document's own layout only — a heading
 * (RST title + underline, or a Markdown {@code #} line) starts a new part and keeps its underline
 * attached; otherwise a blank line is the preferred boundary. A line is never split in the middle.
 * The result is a set of contiguous substrings, so {@link PxChunk#combine(List)} restores the file
 * losslessly (tested invariant).
 * <p>
 * It is deliberately <b>not</b> registered as a {@code @ChunkNorrisComponent}/{@code @Chunker}
 * — that would make it match every file like {@link FullTextChunker} and defeat the
 * fallback semantics. Instead it is a plain Spring {@link Component} injected into
 * {@link ChunkerFactory}, which adds it only when no specific chunker matches a
 * (whitelisted) file — see {@link ChunkerFactory#createChunker(File)}.
 */
@Component
public class DefaultLineBreakTextChunker implements PxChunker {
    public static final String MIME = "text/plain";

    /** Default upper bound of one searchable part in characters (fits common embedding windows). */
    public static final int DEFAULT_CHUNK_SIZE = 2_000;

    /** Default lower bound a part must reach before it is closed at a structural boundary. */
    public static final int DEFAULT_MIN_CHUNK_SIZE = 800;

    private static final int SNIFF_BYTES = 8_192;

    /** Characters that form an RST section-underline (a repeated run of one of these). */
    private static final String UNDERLINE_CHARS = "=-~^\"'*+#_";

    /** Hard upper bound of one part; larger parts dilute the embedding. */
    @Value("${prjxp.text.chunksize:" + DEFAULT_CHUNK_SIZE + "}")
    int chunkSize = DEFAULT_CHUNK_SIZE;

    /** Preferred lower bound: a part is only closed at a structural boundary once it reached this. */
    @Value("${prjxp.text.minchunksize:" + DEFAULT_MIN_CHUNK_SIZE + "}")
    int minChunkSize = DEFAULT_MIN_CHUNK_SIZE;

    @Override
    public boolean matches(File f) {
        return true;   // catch-all; only ever invoked via the ChunkerFactory fallback
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        try {
            String content = SourceTextReader.read(f);
            if (content.isEmpty()) {
                return Stream.of();
            }
            String sniff = content.substring(0, Math.min(SNIFF_BYTES, content.length()));
            if (sniff.indexOf('\0') >= 0) {
                return Stream.of();   // binary file — skip
            }
            return splitByLine(content, f).stream();
        } catch (IOException e) {
            return Stream.of();
        }
    }

    /**
     * Splits the content at line breaks into retrieval-sized parts of at most {@link #chunkSize}
     * characters, preferring structural boundaries (headings, blank lines) once a part reached
     * {@link #minChunkSize}. Lines are never split in the middle — a single line longer than
     * {@link #chunkSize} becomes a part of its own. Each part carries 1-based
     * {@code fromLine}/{@code toLine} (inclusive) bookkeeping.
     */
    private List<PxChunk> splitByLine(String content, File f) {
        String[] lines = content.split("\n", -1);
        int hardMax = Math.max(200, chunkSize);
        int preferredMin = Math.max(0, Math.min(minChunkSize, hardMax));

        List<PxChunk> chunks = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        int part = 0;
        int chunkStartLine = 1;   // 1-based line number of the first line in the current part

        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            int appended = line.length() + (sb.length() > 0 ? 1 : 0);   // +1 for the '\n'
            if (sb.length() > 0 && shouldBreakBefore(lines, i, sb.length(), appended, hardMax, preferredMin)) {
                // Keep the parts contiguous substrings of the original content: include the
                // trailing '\n' (the separator to the next line) so that PxChunk.combine /
                // ContentSplitter.unsplit can reconstruct the file losslessly.
                sb.append('\n');
                chunks.add(createPart(sb.toString(), chunkStartLine, i, part, f));
                sb.setLength(0);
                part++;
                chunkStartLine = i + 1;
            }
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(line);
        }
        if (sb.length() > 0) {
            // The last part has no trailing '\n' (it is the end of the content).
            chunks.add(createPart(sb.toString(), chunkStartLine, lines.length, part, f));
        }
        int total = chunks.size();
        for (PxChunk c : chunks) {
            c.setTotal(total);
        }
        return chunks;
    }

    /**
     * Decides whether line {@code i} starts a new part. Called only when the current part is
     * non-empty, so {@code i >= 1}. The rules are purely structural:
     * <ol>
     *   <li>the configured size would be exceeded — always break;</li>
     *   <li>below the preferred minimum — never break (avoids tiny fragments);</li>
     *   <li>a heading starts here — break, so the title stays with its body;</li>
     *   <li>the previous line is blank — break, so a paragraph is the unit.</li>
     * </ol>
     */
    private boolean shouldBreakBefore(String[] lines, int i, int currentLength, int appended,
                                      int hardMax, int preferredMin) {
        if (currentLength + appended > hardMax) {
            return true;
        }
        if (currentLength < preferredMin) {
            return false;
        }
        if (isHeadingStart(lines, i)) {
            return true;
        }
        return isBlank(lines[i - 1]);
    }

    /**
     * True when line {@code i} opens a heading: a Markdown ATX line ({@code # Title}) or an RST
     * title whose next line is a section underline. Breaking <em>before</em> the title keeps the
     * title and its underline in the same part.
     */
    private static boolean isHeadingStart(String[] lines, int i) {
        String line = lines[i];
        if (isBlank(line)) {
            return false;
        }
        if (line.stripLeading().startsWith("#")) {
            return true;
        }
        return i + 1 < lines.length && isUnderline(lines[i + 1]);
    }

    /** True for an RST section underline: at least three of the same punctuation character. */
    private static boolean isUnderline(String line) {
        String trimmed = line.strip();
        if (trimmed.length() < 3) {
            return false;
        }
        char first = trimmed.charAt(0);
        if (UNDERLINE_CHARS.indexOf(first) < 0) {
            return false;
        }
        for (int i = 1; i < trimmed.length(); i++) {
            if (trimmed.charAt(i) != first) {
                return false;
            }
        }
        return true;
    }

    private static boolean isBlank(String line) {
        return line == null || line.isBlank();
    }

    private PxChunk createPart(String content, int fromLine, int toLine, int part, File f) {
        return PxChunk.create(
                c -> c.setMimeType(MIME),
                // Same ID for every part of the file (like FullTextChunker) so the parts can be
                // recombined via PxChunk.combine; the ":text" suffix distinguishes them from the
                // FullTextChunker's parts (which use the bare absolute path).
                c -> c.setId(f.getAbsolutePath() + ":text"),
                c -> c.setFile(f.getAbsolutePath()),
                c -> c.setPart(part),
                c -> c.setContent(content),
                c -> c.setSize(content.length()),
                c -> c.setOverlap(0),
                c -> c.setFromLine("" + fromLine),
                c -> c.setToLine("" + toLine),
                c -> c.getMetadata().put(PxChunk.PXCHUNK_TYPE, PxChunk.TEXT_MARKER));
    }
}
