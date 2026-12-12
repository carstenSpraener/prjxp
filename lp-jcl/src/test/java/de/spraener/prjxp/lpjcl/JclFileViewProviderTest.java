package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.reader.ReaderSupport;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class JclFileViewProviderTest {

    private final JclFileViewProvider provider = new JclFileViewProvider();

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/jcl/" + name);
    }

    /** The file's real lines: the trailing empty element of a newline-terminated file is dropped. */
    private static String[] fileLines(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] lines = content.split("\r\n|\r|\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty()) {
            lines = Arrays.copyOf(lines, lines.length - 1);
        }
        return lines;
    }

    private static List<PxChunk> chunk(File f) {
        return new JclCodeChunker().chunk(f).toList();
    }

    /**
     * Losslessness: render the combined units, strip the document-view structure (headings,
     * fences, blank separator lines) and assert the remaining lines are exactly the source
     * lines, each exactly once (multiset equality). The fixtures contain no blank lines and no
     * line that looks like a heading or fence, so the structural filter is unambiguous.
     */
    private static void assertLossless(List<PxChunk> units, File f) throws IOException {
        String[] sourceLines = fileLines(f);
        String rendered = new JclFileViewProvider().render(units);
        Map<String, Long> outputCounts = Arrays.stream(rendered.split("\n", -1))
                .filter(l -> !isStructural(l))
                .collect(Collectors.groupingBy(l -> l, Collectors.counting()));
        Map<String, Long> sourceCounts = Arrays.stream(sourceLines)
                .collect(Collectors.groupingBy(l -> l, Collectors.counting()));
        assertThat(outputCounts).as("rendered source lines of %s", f.getName()).isEqualTo(sourceCounts);
    }

    private static boolean isStructural(String line) {
        return line.isEmpty() || line.startsWith("## ") || line.equals("```jcl") || line.equals("```");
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
            c.getMetadata().put(JclCodeSection.METADATA_KEY, section);
        });
    }

    // ------------------------------------------------------------------
    // Identity
    // ------------------------------------------------------------------

    @Test
    void mimeTypeAndLanguage() {
        assertThat(provider.mimeType()).isEqualTo("text/x-jcl-code");
        assertThat(provider.language()).isEqualTo("jcl");
    }

    // ------------------------------------------------------------------
    // Losslessness on the real fixtures
    // ------------------------------------------------------------------

    @Test
    void cardDemo_lossless() throws IOException {
        File f = fixture("CardDemo.jcl");
        List<PxChunk> units = ReaderSupport.combineUnits(chunk(f));
        assertLossless(units, f);
    }

    @Test
    void proc_lossless() throws IOException {
        File f = fixture("Proc.prc");
        List<PxChunk> units = ReaderSupport.combineUnits(chunk(f));
        assertLossless(units, f);
    }

    @Test
    void symbolic_lossless() throws IOException {
        File f = fixture("Symbolic.jcl");
        List<PxChunk> units = ReaderSupport.combineUnits(chunk(f));
        assertLossless(units, f);
    }

    @Test
    void cardDemo_execLineAppearsExactlyOnce() throws IOException {
        File f = fixture("CardDemo.jcl");
        String rendered = provider.render(ReaderSupport.combineUnits(chunk(f)));
        // a line unique to a step must occur exactly once, not twice (frame + step)
        long occurrences = Arrays.stream(rendered.split("\n", -1))
                .filter(l -> l.contains("BNKCSTMT EXEC"))
                .count();
        assertThat(occurrences).as("EXEC line duplicated").isEqualTo(1);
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
        PxChunk m1 = unit("A.S1", "step", "A", "5", "6", "//S1 EXEC PGM=A\n");
        PxChunk m2 = unit("A.S2", "step", "A", "1", "2", "//S2 EXEC PGM=B\n");
        // no frames -> join in fromLine order: S2 (line 1) then S1 (line 5)
        assertThat(provider.render(List.of(m1, m2)))
                .isEqualTo("//S2 EXEC PGM=B\n\n//S1 EXEC PGM=A\n");
    }

    @Test
    void orphanMember_withFramePresent_isAppended() {
        PxChunk frame = unit("BNKSTMTC", "job", null, "1", "14",
                "//* comment\n//BNKSTMTC JOB (001),RUN\n");
        PxChunk orphan = unit("OTHER.S1", "step", "OTHER", "21", "22",
                "//S1 EXEC PGM=X\n");
        String rendered = provider.render(List.of(frame, orphan));
        assertThat(rendered).contains("## BNKSTMTC");
        assertThat(rendered).contains("## OTHER.S1"); // orphan appended after the frame
        assertThat(rendered).contains("//S1 EXEC PGM=X");
    }

    @Test
    void orphanMember_noFrame_isRendered() {
        // no frames -> degraded join of the unit contents (no headings)
        PxChunk orphan = unit("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", "3", "8",
                "//BNKCSTMT EXEC PGM=IKJEFT01\n");
        String rendered = provider.render(List.of(orphan));
        assertThat(rendered).contains("//BNKCSTMT EXEC PGM=IKJEFT01");
    }

    @Test
    void memberSplicedIntoFrameAtItsLineRange() {
        // frame keeps lines 1-2 and 5; the member owns lines 3-4
        PxChunk frame = unit("BNKSTMTC", "job", null, "1", "5", "L1\nL2\nL5\n");
        PxChunk member = unit("BNKSTMTC.S1", "step", "BNKSTMTC", "3", "4", "M3\nM4\n");

        String rendered = provider.render(List.of(frame, member));
        // the member is spliced between L2 and L5, in file-line order
        assertThat(rendered)
                .contains("L1\nL2\n## BNKSTMTC.S1\n\n```jcl\nM3\nM4\n```\n\nL5");
    }

    @Test
    void memberStartingAfterFrameEnd_isStillEmitted() {
        // defensive: a member whose fromLine is beyond the frame's last line must not be lost
        PxChunk frame = unit("BNKSTMTC", "job", null, "1", "2", "L1\nL2\n");
        PxChunk member = unit("BNKSTMTC.S1", "step", "BNKSTMTC", "9", "10", "M9\nM10\n");

        String rendered = provider.render(List.of(frame, member));
        assertThat(rendered).contains("L1\nL2");
        assertThat(rendered).contains("M9\nM10");
    }
}
