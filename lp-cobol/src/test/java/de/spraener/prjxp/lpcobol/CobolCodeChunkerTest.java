package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.util.ContentSplitter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class CobolCodeChunkerTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/cobol/" + name);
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
        return new CobolCodeChunker().chunk(f).toList();
    }

    private static PxChunk byId(List<PxChunk> chunks, String id) {
        return chunks.stream().filter(c -> c.getId().equals(id)).findFirst().orElse(null);
    }

    private static String section(PxChunk c) {
        return c.getMetadata().get(CobolCodeSection.METADATA_KEY);
    }

    // ------------------------------------------------------------------ tiling

    private static void assertTilesFile(List<PxChunk> chunks, File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        assertTilesFile(chunks, fileLines(f), content);
    }

    /**
     * Reassembles the file from the chunks: member units (paragraph/record/...) place
     * their content lines 1:1 onto their line range; frame units (program/copybook/
     * bmsMapset/rawFile) fill exactly the lines their range does not already contain.
     * Parts of one logical unit are unsplit first. The result must equal the file
     * line-for-line (line count and content, byte-for-byte).
     */
    private static void assertTilesFile(List<PxChunk> chunks, String[] fileLines,
                                        String originalContent) {
        Map<String, List<PxChunk>> units = new LinkedHashMap<>();
        for (PxChunk c : chunks) {
            units.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(c);
        }
        String[] result = new String[fileLines.length];
        // members first, frames last: a frame fills exactly the lines its members do not claim
        List<List<PxChunk>> ordered = new ArrayList<>(units.values());
        ordered.sort(Comparator.comparingInt(u -> isFrame(u.get(0)) ? 1 : 0));
        for (List<PxChunk> unit : ordered) {
            unit.sort(Comparator.comparingInt(PxChunk::getPart));
            int from = Integer.parseInt(unit.get(0).getFromLine()) - 1;
            int to = Integer.parseInt(unit.get(unit.size() - 1).getToLine()) - 1;
            String content = new ContentSplitter(1, 0).unsplit(unit);
            String[] lines = content.split("\n", -1);
            assertThat(lines[lines.length - 1])
                    .as("trailing newline of %s", unit.get(0).getId()).isEmpty();
            lines = Arrays.copyOf(lines, lines.length - 1);
            if (isFrame(unit.get(0))) {
                int li = 0;
                for (int i = from; i <= to; i++) {
                    if (result[i] == null) {
                        assertThat(li)
                                .as("frame %s content exhausted at line %d", unit.get(0).getId(), i + 1)
                                .isLessThan(lines.length);
                        result[i] = lines[li++];
                    }
                }
                assertThat(li).as("frame %s has unconsumed content lines", unit.get(0).getId())
                        .isEqualTo(lines.length);
            } else {
                assertThat(lines.length).as("member %s line count", unit.get(0).getId())
                        .isEqualTo(to - from + 1);
                for (int i = from; i <= to; i++) {
                    assertThat(result[i]).as("line %d claimed by two chunks", i + 1).isNull();
                    result[i] = lines[i - from];
                }
            }
        }
        assertThat(result).as("reassembled file").isEqualTo(fileLines);
        String trailing = originalContent.endsWith("\n") ? "\n" : "";
        assertThat(String.join("\n", result) + trailing)
                .as("reassembled content").isEqualTo(originalContent);
    }

    private static boolean isFrame(PxChunk c) {
        String s = section(c);
        return CobolCodeSection.PROGRAM.getName().equals(s)
                || CobolCodeSection.COPYBOOK.getName().equals(s)
                || CobolCodeSection.BMS_MAPSET.getName().equals(s)
                || CobolCodeSection.RAW_FILE.getName().equals(s);
    }

    // ------------------------------------------------------------------ program

    @Test
    void fixedProgram_emitsFrameParagraphsAndRecords() {
        List<PxChunk> chunks = chunk(fixture("FixedProgram.cbl"));

        assertThat(chunks).extracting(PxChunk::getId).containsExactlyInAnyOrder(
                "FixedProgram.cbl:TACARA",
                "FixedProgram.cbl:TACARA.MAIN", "FixedProgram.cbl:TACARA.SETUP-1",
                "FixedProgram.cbl:TACARA.SETUP-2",
                "FixedProgram.cbl:TACARA.TAC-RECORD", "FixedProgram.cbl:TACARA.TAC-REDEF");
        // ids are unique per file (COPY TACREC. occurs twice but creates no copy chunk)
        assertThat(chunks).extracting(PxChunk::getId).doesNotHaveDuplicates();
        assertThat(chunks).noneSatisfy(c ->
                assertThat(c.getId()).as("no separate COPY chunk").contains("COPY"));

        PxChunk frame = byId(chunks, "FixedProgram.cbl:TACARA");
        assertThat(frame).isNotNull();
        assertThat(section(frame)).isEqualTo("program");
        assertThat(frame.getParent()).isNull();
        assertThat(frame.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("TACARA");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("program");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_FQN)).isEqualTo("TACARA");
        assertThat(frame.getEmbeddingPrefix()).isEqualTo("TACARA");
        assertThat(frame.getFromLine()).isEqualTo("1");
        assertThat(frame.getToLine()).isEqualTo("43");
        // the frame keeps the leading comments and division lines, not the members
        assertThat(frame.getContent()).contains("TACARA - FIXED FORMAT TEST PROGRAM");
        assertThat(frame.getContent()).contains("IDENTIFICATION DIVISION.");
        assertThat(frame.getContent()).doesNotContain("MAIN.");
        assertThat(frame.getContent()).doesNotContain("01  TAC-RECORD.");

        PxChunk main = byId(chunks, "FixedProgram.cbl:TACARA.MAIN");
        assertThat(main).isNotNull();
        assertThat(section(main)).isEqualTo("paragraph");
        assertThat(main.getParent()).isEqualTo("TACARA");
        assertThat(main.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("TACARA.MAIN");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("paragraph");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_CONTAINER_FQN)).isEqualTo("TACARA");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_NAME)).isEqualTo("MAIN");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_SIGNATURE_HASH)).isNotBlank();
        assertThat(main.getFromLine()).isEqualTo("21");
        assertThat(main.getToLine()).isEqualTo("38");
        // the COPY statements sit inside MAIN (twice) but never get their own chunk
        assertThat(main.getContent().lines().filter(l -> l.contains("COPY TACREC.")).count())
                .isEqualTo(2);

        for (String id : List.of("FixedProgram.cbl:TACARA.TAC-RECORD", "FixedProgram.cbl:TACARA.TAC-REDEF")) {
            PxChunk record = byId(chunks, id);
            assertThat(record).as(id).isNotNull();
            assertThat(section(record)).isEqualTo("record");
            assertThat(record.getParent()).isEqualTo("TACARA");
            assertThat(record.getMetadata()).as("records are not graph nodes").doesNotContainKey(
                    GraphMetadata.GRAPH_NODE);
            assertThat(record.getMetadata()).doesNotContainKey(SymbolMetadata.SYMBOL_TYPE);
        }
    }

    @Test
    void fixedProgram_tilesFile() throws IOException {
        File f = fixture("FixedProgram.cbl");
        assertTilesFile(chunk(f), f);
    }

    @Test
    void commentHeaderAboveParagraph_belongsToParagraphNotFrame() throws IOException {
        File f = fixture("ProgramWithComments.cbl");
        List<PxChunk> chunks = chunk(f);

        PxChunk main = byId(chunks, "ProgramWithComments.cbl:COMMENTPROG.MAIN");
        assertThat(main).isNotNull();
        assertThat(main.getContent()).contains("comment above MAIN");
        assertThat(main.getContent()).contains("second comment line");
        assertThat(main.getFromLine()).isEqualTo("5"); // extended over both comment lines

        PxChunk frame = byId(chunks, "ProgramWithComments.cbl:COMMENTPROG");
        assertThat(frame).isNotNull();
        assertThat(frame.getContent()).doesNotContain("comment above MAIN");
        assertThat(frame.getContent()).doesNotContain("second comment line");

        assertTilesFile(chunks, f);
    }

    @Test
    void copybook_emitsFrameAndRecords() throws IOException {
        File f = fixture("FixedCopybook.cpy");
        List<PxChunk> chunks = chunk(f);

        assertThat(chunks).extracting(PxChunk::getId).containsExactlyInAnyOrder(
                "FixedCopybook.cpy:FIXEDCOPYBOOK", "FixedCopybook.cpy:FIXEDCOPYBOOK.TAC-RECORD",
                "FixedCopybook.cpy:FIXEDCOPYBOOK.TAC-OTHER");

        PxChunk frame = byId(chunks, "FixedCopybook.cpy:FIXEDCOPYBOOK");
        assertThat(frame).isNotNull();
        assertThat(section(frame)).isEqualTo("copybook");
        assertThat(frame.getParent()).isNull();
        assertThat(frame.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("FIXEDCOPYBOOK");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("copybook");
        assertThat(frame.getEmbeddingPrefix()).isEqualTo("FIXEDCOPYBOOK");
        // the 77 constant is frame content; the comment header was absorbed by the first record
        assertThat(frame.getContent()).contains("77  TAC-CONST");
        assertThat(frame.getContent()).doesNotContain("TACREC - COPYBOOK FIXTURE");

        for (String id : List.of("FixedCopybook.cpy:FIXEDCOPYBOOK.TAC-RECORD",
                "FixedCopybook.cpy:FIXEDCOPYBOOK.TAC-OTHER")) {
            PxChunk record = byId(chunks, id);
            assertThat(record).as(id).isNotNull();
            assertThat(section(record)).isEqualTo("copybookRecord");
            assertThat(record.getParent()).isEqualTo("FIXEDCOPYBOOK");
            assertThat(record.getMetadata()).as("copybook records are not graph nodes")
                    .doesNotContainKey(GraphMetadata.GRAPH_NODE);
        }
        assertThat(byId(chunks, "FixedCopybook.cpy:FIXEDCOPYBOOK.TAC-RECORD").getContent())
                .contains("TACREC - COPYBOOK FIXTURE"); // comment header absorbed

        assertTilesFile(chunks, f);
    }

    @Test
    void multiProgram_emitsTwoFramesWithDistinctIds() throws IOException {
        File f = fixture("MultiProgram.cbl");
        List<PxChunk> chunks = chunk(f);

        PxChunk one = byId(chunks, "MultiProgram.cbl:PROG-ONE");
        PxChunk two = byId(chunks, "MultiProgram.cbl:PROG-TWO");
        assertThat(one).isNotNull();
        assertThat(two).isNotNull();
        assertThat(one.getId()).isNotEqualTo(two.getId());
        assertThat(one.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("PROG-ONE");
        assertThat(two.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("PROG-TWO");
        assertThat(one.getFromLine()).isEqualTo("1");
        assertThat(one.getToLine()).isEqualTo("13"); // up to the line before PROG-TWO starts
        assertThat(two.getFromLine()).isEqualTo("14");
        assertThat(two.getToLine()).isEqualTo("20");

        assertTilesFile(chunks, f);
    }

    @Test
    void duplicateParagraphNames_getDisambiguatedIds() throws IOException {
        File f = fixture("DuplicateParagraph.cbl");
        List<PxChunk> chunks = chunk(f);

        // Legacy sources may repeat a paragraph name; the first keeps it, later ones get -N.
        PxChunk first = byId(chunks, "DuplicateParagraph.cbl:DUPTEST.DUP");
        PxChunk second = byId(chunks, "DuplicateParagraph.cbl:DUPTEST.DUP-2");
        assertThat(first).as("first DUP paragraph").isNotNull();
        assertThat(second).as("second DUP paragraph").isNotNull();
        assertThat(chunks).extracting(PxChunk::getId).doesNotHaveDuplicates();
        assertThat(first.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("DUPTEST.DUP");
        assertThat(second.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("DUPTEST.DUP-2");

        assertTilesFile(chunks, f);
    }

    @Test
    void largeFile_yieldsMultiPartFrameWithSameIdAndParent(@TempDir Path tempDir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("IDENTIFICATION DIVISION.\n");
        sb.append("PROGRAM-ID. BIGPROG.\n");
        sb.append("DATA DIVISION.\n");
        sb.append("WORKING-STORAGE SECTION.\n");
        for (int i = 0; i < 100; i++) {
            // two-space indent keeps index 6 a letter, so detectFormat votes FREE
            sb.append("  05  WS-").append(i).append(" PIC X(80) VALUE SPACES.\n");
        }
        sb.append("PROCEDURE DIVISION.\n");
        sb.append("MAIN.\n");
        sb.append("    CONTINUE.\n");
        sb.append("END PROGRAM BIGPROG.\n");
        File f = tempDir.resolve("BigProg.cbl").toFile();
        Files.writeString(f.toPath(), sb.toString(), StandardCharsets.UTF_8);

        List<PxChunk> chunks = new CobolCodeChunker().chunk(f).toList();
        List<PxChunk> frameParts = chunks.stream()
                .filter(c -> "BigProg.cbl:BIGPROG".equals(c.getId())).toList();

        assertThat(frameParts.size()).isGreaterThan(1);
        assertThat(frameParts).allSatisfy(c -> {
            assertThat(c.getTotal()).as("total").isEqualTo(frameParts.size());
            assertThat(c.getParent()).isNull();
            assertThat(c.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("BIGPROG");
        });
        assertThat(frameParts.stream().map(PxChunk::getPart).toList())
                .containsExactlyElementsOf(IntStream.range(0, frameParts.size()).boxed().toList());

        assertTilesFile(chunks, f);
    }

    @Test
    void fileWithoutProgramId_fallsBackToRawFile(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("NoProgram.cbl").toFile();
        String content = "IDENTIFICATION DIVISION.\n* just a comment\nDATA DIVISION.\n";
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);

        List<PxChunk> chunks = new CobolCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1);
        PxChunk c = chunks.get(0);
        assertThat(c.getId()).isEqualTo(f.getAbsolutePath());
        assertThat(c.getMetadata().get(CobolCodeSection.METADATA_KEY)).isEqualTo("rawFile");
        assertThat(c.getMetadata()).doesNotContainKey(GraphMetadata.GRAPH_NODE);
        assertThat(c.getContent()).isEqualTo(content);
        assertThat(c.getFromLine()).isEqualTo("1");
        assertThat(c.getToLine()).isEqualTo("3");
    }

    @Test
    void copybookWithRecordOpenAtEof_closesAtLastLine(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Open.cpy").toFile();
        Files.writeString(f.toPath(),
                "0001  * header\n0002      01  REC-A.\n0003\t    05  F1 PIC X.\n",
                StandardCharsets.UTF_8);

        List<PxChunk> chunks = new CobolCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1); // the record absorbs everything: no frame
        PxChunk record = chunks.get(0);
        assertThat(record.getId()).isEqualTo("Open.cpy:OPEN.REC-A");
        assertThat(record.getFromLine()).isEqualTo("1"); // comment header absorbed
        assertThat(record.getToLine()).isEqualTo("3");  // closed at EOF
        assertTilesFile(chunks, f);
    }

    @Test
    void fileWithoutTrailingNewline_keepsRealLineCount(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("NoNewline.cbl").toFile();
        Files.writeString(f.toPath(), "IDENTIFICATION DIVISION.\nPROGRAM-ID. NONL.");

        List<PxChunk> chunks = new CobolCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getId()).isEqualTo("NoNewline.cbl:NONL");
        assertThat(chunks.get(0).getFromLine()).isEqualTo("1");
        assertThat(chunks.get(0).getToLine()).isEqualTo("2"); // 2 real lines, no phantom
        assertTilesFile(chunks, f);
    }

    @Test
    void emptyFile_yieldsEmptyRawFileChunk(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Empty.cbl").toFile();
        Files.writeString(f.toPath(), "");

        List<PxChunk> chunks = new CobolCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getId()).isEqualTo(f.getAbsolutePath());
        assertThat(chunks.get(0).getContent()).isEmpty();
    }

    @Test
    void matches_cobolExtensionsCaseInsensitive() {
        CobolCodeChunker uut = new CobolCodeChunker();
        assertThat(uut.matches(new File("A.cbl"))).isTrue();
        assertThat(uut.matches(new File("A.CBL"))).isTrue();
        assertThat(uut.matches(new File("A.cob"))).isTrue();
        assertThat(uut.matches(new File("A.cpy"))).isTrue();
        assertThat(uut.matches(new File("A.bms"))).isFalse();
        assertThat(uut.matches(new File("A.java"))).isFalse();
    }

    @Test
    void packFindPxChunkers_returnsExactlyOneChunkerPerClaimedExtension() {
        CobolLanguagePack pack = new CobolLanguagePack();
        for (String name : List.of("A.cbl", "A.COB", "a.cpy", "a.bms")) {
            assertThat(pack.findPxChunkers(new File(name)))
                    .as(name).hasSize(1);
        }
        for (String name : List.of("A.java", "A.txt", "A.bm", "A")) {
            assertThat(pack.findPxChunkers(new File(name)))
                    .as(name).isEmpty();
        }
        Stream<PxChunker> cbl = pack.findPxChunkers(new File("A.cbl"));
        assertThat(cbl).element(0).isInstanceOf(CobolCodeChunker.class);
        Stream<PxChunker> bms = pack.findPxChunkers(new File("a.bms"));
        assertThat(bms).element(0).isInstanceOf(CobolBmsChunker.class);
    }

    // ------------------------------------------------------------------ ids & section

    @Test
    void memberIds_normalizeAndCompose() {
        assertThat(CobolMemberIds.normalize("  tacara ")).isEqualTo("TACARA");
        assertThat(CobolMemberIds.normalize("\"TACARA\"")).isEqualTo("TACARA");
        assertThat(CobolMemberIds.normalize("'TACARA'")).isEqualTo("TACARA");
        assertThat(CobolMemberIds.normalize(null)).isEmpty();

        assertThat(CobolMemberIds.fileBase(new File("TACREC.CPY"))).isEqualTo("TACREC");
        assertThat(CobolMemberIds.fileBase(new File("tacrec.cpy"))).isEqualTo("TACREC");
        assertThat(CobolMemberIds.fileBase(new File("NOEXT"))).isEqualTo("NOEXT");

        assertThat(CobolMemberIds.paragraphId("TACARA", "SETUP-1")).isEqualTo("TACARA.SETUP-1");
        assertThat(CobolMemberIds.recordId("TACARA", "TAC-RECORD")).isEqualTo("TACARA.TAC-RECORD");
        assertThat(CobolMemberIds.copybookId(new File("TACREC.CPY"))).isEqualTo("TACREC");
        assertThat(CobolMemberIds.bmsMapId("COTRTLI", "CTRTLIA")).isEqualTo("COTRTLI.CTRTLIA");
    }

    @Test
    void codeSection_fromName() {
        assertThat(CobolCodeSection.fromName("program")).isEqualTo(CobolCodeSection.PROGRAM);
        assertThat(CobolCodeSection.fromName("copybookRecord")).isEqualTo(CobolCodeSection.COPYBOOK_RECORD);
        assertThat(CobolCodeSection.fromName("bmsMap")).isEqualTo(CobolCodeSection.BMS_MAP);
        assertThat(CobolCodeSection.fromName("nope")).isEqualTo(CobolCodeSection.RAW_FILE);
        assertThat(CobolCodeSection.PROGRAM.getName()).isEqualTo("program");
        assertThat(CobolCodeSection.METADATA_KEY).isEqualTo("cobol_code_section");
    }
}
