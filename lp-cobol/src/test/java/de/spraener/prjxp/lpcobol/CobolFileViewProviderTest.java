package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.reader.ReaderSupport;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class CobolFileViewProviderTest {

    private final CobolFileViewProvider provider = new CobolFileViewProvider();

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/cobol/" + name);
    }

    /** The file's real lines: the trailing empty element of a newline-terminated file is dropped. */
    private static String[] fileLines(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        return CobolCodeChunker.stripTrailingEmpty(content.split("\r\n|\r|\n", -1));
    }

    /** Chunk with the pack's chunker for the file's extension. */
    private static List<PxChunk> chunk(File f) {
        if (f.getName().toLowerCase(Locale.ROOT).endsWith(".bms")) {
            return new CobolBmsChunker().chunk(f).toList();
        }
        return new CobolCodeChunker().chunk(f).toList();
    }

    /**
     * Losslessness: render the combined units, strip the document-view structure (headings,
     * fences, blank separator lines) and assert the remaining lines are exactly the source
     * lines, each exactly once (multiset equality). The fixtures contain no blank lines and no
     * line that looks like a heading or fence, so the structural filter is unambiguous.
     */
    private static void assertLossless(List<PxChunk> units, File f) throws IOException {
        String[] sourceLines = fileLines(f);
        String rendered = new CobolFileViewProvider().render(units);
        Map<String, Long> outputCounts = Arrays.stream(rendered.split("\n", -1))
                .filter(l -> !isStructural(l))
                .collect(Collectors.groupingBy(l -> l, Collectors.counting()));
        Map<String, Long> sourceCounts = Arrays.stream(sourceLines)
                .collect(Collectors.groupingBy(l -> l, Collectors.counting()));
        assertThat(outputCounts).as("rendered source lines of %s", f.getName()).isEqualTo(sourceCounts);
    }

    private static boolean isStructural(String line) {
        return line.isEmpty() || line.startsWith("## ") || line.equals("```cobol") || line.equals("```");
    }

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private static PxChunk unit(String id, String section, String parent,
                                String fromLine, String toLine, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setFromLine(fromLine);
            c.setToLine(toLine);
            c.setContent(content);
            c.getMetadata().put(CobolCodeSection.METADATA_KEY, section);
        });
    }

    // ------------------------------------------------------------------
    // Identity
    // ------------------------------------------------------------------

    @Test
    void mimeTypeAndLanguage() {
        assertThat(provider.mimeType()).isEqualTo("text/x-cobol-code");
        assertThat(provider.language()).isEqualTo("cobol");
    }

    // ------------------------------------------------------------------
    // Losslessness on the real fixtures
    // ------------------------------------------------------------------

    @Test
    void fixedProgram_lossless() throws IOException {
        File f = fixture("FixedProgram.cbl");
        List<PxChunk> units = ReaderSupport.combineUnits(chunk(f));
        assertLossless(units, f);
    }

    @Test
    void fixedCopybook_lossless() throws IOException {
        File f = fixture("FixedCopybook.cpy");
        List<PxChunk> units = ReaderSupport.combineUnits(chunk(f));
        assertLossless(units, f);
    }

    @Test
    void simpleBms_lossless() throws IOException {
        File f = fixture("Simple.bms");
        List<PxChunk> units = ReaderSupport.combineUnits(chunk(f));
        assertLossless(units, f);
    }

    @Test
    void fixedProgram_noParagraphBodyDuplicated() throws IOException {
        File f = fixture("FixedProgram.cbl");
        String rendered = provider.render(ReaderSupport.combineUnits(chunk(f)));
        // a line unique to a paragraph body must occur exactly once, not twice
        long occurrences = Arrays.stream(rendered.split("\n", -1))
                .filter(l -> l.contains("XCTL PROGRAM('TACMENU')"))
                .count();
        assertThat(occurrences).as("paragraph body line duplicated").isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // Degraded / edge cases
    // ------------------------------------------------------------------

    @Test
    void emptyList_emptyString() {
        assertThat(provider.render(List.of())).isEmpty();
    }

    @Test
    void nullInput_emptyString() {
        assertThat(provider.render(null)).isEmpty();
    }

    @Test
    void noFrames_joinsAllUnitsInLineOrder() {
        PxChunk m1 = unit("A.P1", "paragraph", "A", "5", "6", "P1.\n");
        PxChunk m2 = unit("A.P2", "paragraph", "A", "1", "2", "P2.\n");
        // no frames -> join in fromLine order: P2 (line 1) then P1 (line 5)
        assertThat(provider.render(List.of(m1, m2))).isEqualTo("P2.\n\nP1.\n");
    }

    @Test
    void orphanMember_withFramePresent_isAppended() {
        PxChunk frame = unit("TACARA", "program", null, "1", "20",
                "IDENTIFICATION DIVISION.\nPROGRAM-ID. TACARA.\n");
        PxChunk orphan = unit("OTHER.MAIN", "paragraph", "OTHER", "21", "22",
                "MAIN.\n    CONTINUE.\n");
        String rendered = provider.render(List.of(frame, orphan));
        assertThat(rendered).contains("## TACARA");
        assertThat(rendered).contains("## OTHER.MAIN"); // orphan appended after the frame
        assertThat(rendered).contains("MAIN.");
    }

    @Test
    void orphanMember_noFrame_isRendered() {
        PxChunk orphan = unit("TACARA.MAIN", "paragraph", "TACARA", "21", "38",
                "MAIN.\n    CONTINUE.\n");
        String rendered = provider.render(List.of(orphan));
        assertThat(rendered).contains("MAIN.");
        assertThat(rendered).contains("CONTINUE.");
    }

    @Test
    void memberSplicedIntoFrameAtItsLineRange() {
        // frame keeps lines 1-2 and 5; the member owns lines 3-4
        PxChunk frame = unit("TACARA", "program", null, "1", "5", "L1\nL2\nL5\n");
        PxChunk member = unit("TACARA.MAIN", "paragraph", "TACARA", "3", "4", "M3\nM4\n");

        String rendered = provider.render(List.of(frame, member));
        // the member is spliced between L2 and L5, in file-line order
        assertThat(rendered)
                .contains("L1\nL2\n## TACARA.MAIN\n\n```cobol\nM3\nM4\n```\n\nL5");
    }
}
