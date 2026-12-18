package de.spraener.prjxp.chuno;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

class DefaultLineBreakTextChunkerTest {

    @TempDir
    Path tempDir;

    private final DefaultLineBreakTextChunker uut = new DefaultLineBreakTextChunker();

    @Test
    void smallFileYieldsSinglePartWithExactContent() throws Exception {
        String content = IntStream.rangeClosed(1, 30)
                .mapToObj(i -> "line " + i)
                .collect(Collectors.joining("\n"));
        File f = tempDir.resolve("small.txt").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSize(1);
        PxChunk part = parts.get(0);
        assertThat(part.getMimeType()).isEqualTo(DefaultLineBreakTextChunker.MIME);
        assertThat(part.getMetadata().get(PxChunk.PXCHUNK_TYPE)).isEqualTo(PxChunk.TEXT_MARKER);
        assertThat(part.getId()).isEqualTo(f.getAbsolutePath() + ":text");
        assertThat(part.getFile()).isEqualTo(f.getAbsolutePath());
        assertThat(part.getOverlap()).isZero();
        assertThat(part.getPart()).isZero();
        assertThat(part.getTotal()).isEqualTo(1);
        assertThat(part.getFromLine()).isEqualTo("1");
        assertThat(part.getToLine()).isEqualTo("30");
        assertThat(part.getContent()).isEqualTo(content);
        // The single part must recombine losslessly.
        assertThat(PxChunk.combine(new ArrayList<>(parts)).getContent()).isEqualTo(content);
    }

    @Test
    void largeFileSplitsAtLineBoundariesAndRecombinesLosslessly() throws Exception {
        // 500 lines of 100 chars each (~50k chars) → several parts, split at line boundaries.
        String content = IntStream.rangeClosed(1, 500)
                .mapToObj(i -> "L" + i + " " + "x".repeat(97))   // 1 + 3 + 1 + 97 = 102 chars/line
                .collect(Collectors.joining("\n"));
        File f = tempDir.resolve("large.txt").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSizeGreaterThanOrEqualTo(2);
        assertThat(parts).allSatisfy(p -> {
            assertThat(p.getMimeType()).isEqualTo(DefaultLineBreakTextChunker.MIME);
            assertThat(p.getMetadata().get(PxChunk.PXCHUNK_TYPE)).isEqualTo(PxChunk.TEXT_MARKER);
            assertThat(p.getId()).isEqualTo(f.getAbsolutePath() + ":text");   // same ID for every part
            assertThat(p.getTotal()).isEqualTo(parts.size());
            // Never split in the middle of a line: no part may end without a '\n' except the last.
            boolean isLast = p.getPart() == parts.size() - 1;
            if (!isLast) {
                assertThat(p.getContent()).endsWith("\n");
            }
        });
        // Parts are ordered and cover the whole file.
        assertThat(parts.get(0).getPart()).isZero();
        assertThat(parts.get(parts.size() - 1).getPart()).isEqualTo(parts.size() - 1);
        // The key invariant: recombining the parts reconstructs the original content.
        assertThat(PxChunk.combine(new ArrayList<>(parts)).getContent()).isEqualTo(content);
    }

    @Test
    void overlongSingleLineBecomesItsOwnPart() throws Exception {
        // A single line longer than PART_SIZE must not be split in the middle.
        String content = "a".repeat(30_000);
        File f = tempDir.resolve("oneline.txt").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSize(1);
        assertThat(parts.get(0).getContent()).isEqualTo(content);
    }

    @Test
    void binaryFileYieldsNoChunks() throws Exception {
        File f = tempDir.resolve("bin.dat").toFile();
        Files.write(f.toPath(), new byte[]{'a', 0, 'b'});

        assertThat(uut.chunk(f)).isEmpty();
    }

    @Test
    void emptyFileYieldsNoChunks() throws Exception {
        File f = tempDir.resolve("empty.txt").toFile();
        Files.writeString(f.toPath(), "");

        assertThat(uut.chunk(f)).isEmpty();
    }

    @Test
    void latin1FileIsDecodedInsteadOfBeingDropped() throws Exception {
        // Legacy Java/JSP/SQL sources are frequently ISO-8859-1. Reading them strictly as
        // UTF-8 throws MalformedInputException, which used to make the file vanish from
        // the index without any log entry.
        File f = tempDir.resolve("latin1.sql").toFile();
        Files.write(f.toPath(), "insert into t values ('Prüfung');\n".getBytes(StandardCharsets.ISO_8859_1));

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSize(1);
        assertThat(parts.get(0).getContent()).contains("Prüfung");
    }

    @Test
    void unreadableFileYieldsNoChunksWithoutException() throws Exception {
        // A directory reliably triggers an IOException in Files.readString on every platform/user.
        Path dir = Files.createDirectory(tempDir.resolve("adir"));

        assertThat(uut.chunk(dir.toFile())).isEmpty();
    }

    @Test
    void matchesIsAlwaysTrueAsCatchAllFallback() throws Exception {
        File f = tempDir.resolve("anything.xyz").toFile();
        Files.writeString(f.toPath(), "irrelevant");

        assertThat(uut.matches(f)).isTrue();
    }

    // ---- focus: smaller, structure-aware parts ----

    /** A ~510-char paragraph without internal line breaks. */
    private static String paragraph(int i) {
        return "Paragraph " + i + " " + "word ".repeat(100).trim();
    }

    @Test
    void paragraphsArePackedIntoFocusedPartsInsteadOfOneGiantPart() throws Exception {
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            if (i > 1) {
                sb.append("\n\n");
            }
            sb.append(paragraph(i));
        }
        String content = sb.toString();
        File f = tempDir.resolve("focused.txt").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        // The old 20k packer produced a single ~6k part; focus means several bounded parts.
        assertThat(parts).hasSizeGreaterThan(1);
        assertThat(parts).allSatisfy(p ->
                assertThat(p.getContent().length()).isLessThanOrEqualTo(uut.chunkSize));
        assertThat(PxChunk.combine(new ArrayList<>(parts)).getContent()).isEqualTo(content);
        // The line ranges stay contiguous, so "file:line" anchors and readFile(offset) are exact.
        for (int i = 1; i < parts.size(); i++) {
            int previousTo = Integer.parseInt(parts.get(i - 1).getToLine());
            int currentFrom = Integer.parseInt(parts.get(i).getFromLine());
            assertThat(currentFrom).isEqualTo(previousTo + 1);
        }
        assertThat(Integer.parseInt(parts.get(parts.size() - 1).getToLine()))
                .isEqualTo(content.split("\n", -1).length);
    }

    @Test
    void configuredChunkSizeIsHonouredAndStillRecombinesLosslessly() throws Exception {
        uut.chunkSize = 300;
        uut.minChunkSize = 0;
        String content = IntStream.rangeClosed(1, 20)
                .mapToObj(i -> "line " + i + " " + "y".repeat(40))   // ~50 chars/line
                .collect(Collectors.joining("\n"));
        File f = tempDir.resolve("configured.txt").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSizeGreaterThan(1);
        assertThat(parts).allSatisfy(p ->
                assertThat(p.getContent().length()).isLessThanOrEqualTo(uut.chunkSize));
        assertThat(PxChunk.combine(new ArrayList<>(parts)).getContent()).isEqualTo(content);
    }

    @Test
    void aHeadingKeepsItsUnderlineInTheSamePart() throws Exception {
        // Generic structure rule (RST/Markdown style): a title line followed by an underline
        // is never separated from it — otherwise a part would start with a meaningless "=====".
        StringBuilder sb = new StringBuilder();
        for (int i = 1; i <= 6; i++) {
            if (i > 1) {
                sb.append("\n\n");
            }
            sb.append("Section ").append(i).append('\n')
                    .append("=".repeat("Section ".length() + 1)).append("\n\n")
                    .append(paragraph(i));
        }
        String content = sb.toString();
        File f = tempDir.resolve("headings.rst").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSizeGreaterThan(1);
        assertThat(parts).allSatisfy(p ->
                assertThat(p.getContent()).doesNotStartWith("=".repeat("Section ".length() + 1)));
        assertThat(PxChunk.combine(new ArrayList<>(parts)).getContent()).isEqualTo(content);
    }

    @Test
    void markdownHeadingStartsANewPart() throws Exception {
        uut.chunkSize = 400;
        uut.minChunkSize = 0;
        String content = "# First topic\n" + paragraph(1) + "\n"
                + paragraph(2) + "\n"
                + "# Second topic\n" + paragraph(3);
        File f = tempDir.resolve("md.md").toFile();
        Files.writeString(f.toPath(), content);

        List<PxChunk> parts = uut.chunk(f).toList();

        assertThat(parts).hasSizeGreaterThan(1);
        assertThat(parts).anySatisfy(p -> assertThat(p.getContent()).startsWith("# Second topic"));
        assertThat(PxChunk.combine(new ArrayList<>(parts)).getContent()).isEqualTo(content);
    }

    @Test
    void defaultSizesAreFocusedAndModelAgnostic() {
        // Guard the contract: the text fallback chunks for retrieval, not for archival. The
        // defaults are deliberately far below the old 20k archival size and configurable per
        // deployment (prjxp.text.chunksize / prjxp.text.minchunksize).
        assertThat(DefaultLineBreakTextChunker.DEFAULT_CHUNK_SIZE).isLessThanOrEqualTo(4_000);
        assertThat(DefaultLineBreakTextChunker.DEFAULT_MIN_CHUNK_SIZE)
                .isLessThan(DefaultLineBreakTextChunker.DEFAULT_CHUNK_SIZE);
        assertThat(uut.chunkSize).isEqualTo(DefaultLineBreakTextChunker.DEFAULT_CHUNK_SIZE);
        assertThat(uut.minChunkSize).isEqualTo(DefaultLineBreakTextChunker.DEFAULT_MIN_CHUNK_SIZE);
    }
}
