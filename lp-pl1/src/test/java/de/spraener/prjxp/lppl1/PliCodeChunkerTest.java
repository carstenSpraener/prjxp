package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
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

import static org.assertj.core.api.Assertions.assertThat;

class PliCodeChunkerTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/pli/" + name);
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
        return new PliCodeChunker().chunk(f).toList();
    }

    private static PxChunk byId(List<PxChunk> chunks, String id) {
        return chunks.stream().filter(c -> c.getId().equals(id)).findFirst().orElse(null);
    }

    private static String section(PxChunk c) {
        return c.getMetadata().get(PliCodeSection.METADATA_KEY);
    }

    // ------------------------------------------------------------------ tiling

    private static void assertTilesFile(List<PxChunk> chunks, File f) throws IOException {
        assertTilesFile(chunks, fileLines(f), Files.readString(f.toPath(), StandardCharsets.UTF_8));
    }

    /**
     * Reassembles the file from the chunks: member units (nested procedure/label) place their
     * content lines 1:1 onto their line range; frame units (header/top-level procedure/rawFile)
     * fill exactly the lines their range does not already contain. Parts of one logical unit
     * are unsplit first. The result must equal the file line-for-line.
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
        if (PliCodeSection.HEADER.getName().equals(s) || PliCodeSection.RAW_FILE.getName().equals(s)) {
            return true;
        }
        return PliCodeSection.PROCEDURE.getName().equals(s) && c.getParent() == null;
    }

    // ------------------------------------------------------------------ Main.pli

    @Test
    void mainPl1_emitsExpectedIds() {
        List<PxChunk> chunks = chunk(fixture("Main.pli"));

        assertThat(chunks).extracting(PxChunk::getId).containsExactlyInAnyOrder(
                "Main.pli:MAIN.PROLOGUE", "Main.pli:MAIN", "Main.pli:MAIN.NESTED",
                "Main.pli:MAIN.READ_LOOP", "Main.pli:MAIN.WRITE_OUT");
        assertThat(chunks).extracting(PxChunk::getId).doesNotHaveDuplicates();
    }

    @Test
    void mainPl1_graphNodeOnlyOnProcedures() {
        List<PxChunk> chunks = chunk(fixture("Main.pli"));

        assertThat(byId(chunks, "Main.pli:MAIN").getMetadata().get(GraphMetadata.GRAPH_NODE))
                .isEqualTo("MAIN");
        assertThat(byId(chunks, "Main.pli:MAIN.NESTED").getMetadata().get(GraphMetadata.GRAPH_NODE))
                .isEqualTo("MAIN.NESTED");
        assertThat(byId(chunks, "Main.pli:MAIN.PROLOGUE").getMetadata())
                .as("header is not a graph node").doesNotContainKey(GraphMetadata.GRAPH_NODE);
        assertThat(byId(chunks, "Main.pli:MAIN.READ_LOOP").getMetadata())
                .as("label is not a graph node").doesNotContainKey(GraphMetadata.GRAPH_NODE);
        assertThat(byId(chunks, "Main.pli:MAIN.WRITE_OUT").getMetadata())
                .doesNotContainKey(GraphMetadata.GRAPH_NODE);
    }

    @Test
    void mainPl1_symbolMetadata() {
        List<PxChunk> chunks = chunk(fixture("Main.pli"));

        PxChunk main = byId(chunks, "Main.pli:MAIN");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("procedure");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_FQN)).isEqualTo("MAIN");
        assertThat(main.getMetadata().get(SymbolMetadata.SYMBOL_NAME)).isEqualTo("MAIN");

        PxChunk nested = byId(chunks, "Main.pli:MAIN.NESTED");
        assertThat(nested.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("procedure");
        assertThat(nested.getMetadata().get(SymbolMetadata.SYMBOL_CONTAINER_FQN)).isEqualTo("MAIN");
        assertThat(nested.getMetadata().get(SymbolMetadata.SYMBOL_NAME)).isEqualTo("NESTED");
        assertThat(nested.getMetadata().get(SymbolMetadata.SYMBOL_SIGNATURE_HASH)).isNotBlank();

        assertThat(byId(chunks, "Main.pli:MAIN.PROLOGUE").getMetadata())
                .doesNotContainKey(SymbolMetadata.SYMBOL_TYPE);
        assertThat(byId(chunks, "Main.pli:MAIN.READ_LOOP").getMetadata())
                .doesNotContainKey(SymbolMetadata.SYMBOL_TYPE);
    }

    @Test
    void mainPl1_nestedNotDuplicatedInOuterFrame() {
        List<PxChunk> chunks = chunk(fixture("Main.pli"));

        PxChunk main = byId(chunks, "Main.pli:MAIN");
        // the outer frame excludes the nested procedure's lines
        assertThat(main.getContent()).doesNotContain("NESTED: PROCEDURE");
        assertThat(main.getContent()).doesNotContain("END NESTED;");
        // the CALL sits inside the WRITE_OUT label, so it is not in the frame either
        assertThat(main.getContent()).doesNotContain("CALL NESTED");
        // but keeps its own statements
        assertThat(main.getContent()).contains("MAIN: PROCEDURE OPTIONS(MAIN);");
        assertThat(main.getContent()).contains("DCL INPUT FILE;");
        assertThat(main.getContent()).contains("END MAIN;");

        PxChunk nested = byId(chunks, "Main.pli:MAIN.NESTED");
        assertThat(nested.getContent()).contains("NESTED: PROCEDURE (R);");
        assertThat(nested.getContent()).contains("END NESTED;");

        // the CALL is owned by the WRITE_OUT label
        assertThat(byId(chunks, "Main.pli:MAIN.WRITE_OUT").getContent())
                .contains("CALL NESTED (STMT_REC);");
    }

    @Test
    void mainPl1_embeddingPrefix() {
        List<PxChunk> chunks = chunk(fixture("Main.pli"));

        assertThat(byId(chunks, "Main.pli:MAIN.PROLOGUE").getEmbeddingPrefix()).isEqualTo("MAIN");
        assertThat(byId(chunks, "Main.pli:MAIN").getEmbeddingPrefix()).isEqualTo("MAIN");
        assertThat(byId(chunks, "Main.pli:MAIN.NESTED").getEmbeddingPrefix()).isEqualTo("MAIN");
        assertThat(byId(chunks, "Main.pli:MAIN.READ_LOOP").getEmbeddingPrefix()).isEqualTo("MAIN");
    }

    @Test
    void mainPl1_tilesFile() throws IOException {
        File f = fixture("Main.pli");
        assertTilesFile(chunk(f), f);
    }

    @Test
    void helperPl1_singleTopLevelProcedure() throws IOException {
        File f = fixture("Helper.pli");
        List<PxChunk> chunks = chunk(f);

        // no header (file starts with the procedure), no nested, no labels
        assertThat(chunks).extracting(PxChunk::getId).containsExactly("Helper.pli:HELPER");
        assertThat(byId(chunks, "Helper.pli:HELPER").getParent()).isNull();
        assertThat(byId(chunks, "Helper.pli:HELPER").getMetadata().get(GraphMetadata.GRAPH_NODE))
                .isEqualTo("HELPER");
        assertTilesFile(chunks, f);
    }

    @Test
    void commentsPl1_tilesFile() throws IOException {
        File f = fixture("Comments.pli");
        List<PxChunk> chunks = chunk(f);

        // header (the 3-line block comment + *PROCESS) + the procedure
        assertThat(chunks).extracting(PxChunk::getId)
                .containsExactlyInAnyOrder("Comments.pli:COMMENTS.PROLOGUE", "Comments.pli:COMMENTS");
        assertTilesFile(chunks, f);
    }

    @Test
    void fileWithoutProcedures_fallsBackToRawFile(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("NoProc.pli").toFile();
        String content = "DCL X FIXED;\nX = 1;\n";
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);

        List<PxChunk> chunks = new PliCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1);
        PxChunk c = chunks.get(0);
        assertThat(c.getId()).isEqualTo(f.getAbsolutePath());
        assertThat(section(c)).isEqualTo("rawFile");
        assertThat(c.getMetadata()).doesNotContainKey(GraphMetadata.GRAPH_NODE);
        assertThat(c.getContent()).isEqualTo(content);
    }

    @Test
    void largeProcedure_yieldsMultiPartFrameWithSameIdAndParent(@TempDir Path tempDir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("BIG: PROCEDURE;\n");
        for (int i = 0; i < 200; i++) {
            sb.append("DCL X").append(i).append(" FIXED;\n");
        }
        sb.append("END BIG;\n");
        File f = tempDir.resolve("Big.pli").toFile();
        Files.writeString(f.toPath(), sb.toString(), StandardCharsets.UTF_8);

        List<PxChunk> chunks = new PliCodeChunker().chunk(f).toList();
        List<PxChunk> frameParts = chunks.stream()
                .filter(c -> "Big.pli:BIG".equals(c.getId())).toList();

        assertThat(frameParts.size()).isGreaterThan(1);
        assertThat(frameParts).allSatisfy(c -> {
            assertThat(c.getTotal()).as("total").isEqualTo(frameParts.size());
            assertThat(c.getParent()).isNull();
            assertThat(c.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("BIG");
        });

        assertTilesFile(chunks, f);
    }

    @Test
    void matches_pliExtensionsCaseInsensitive() {
        PliCodeChunker uut = new PliCodeChunker();
        assertThat(uut.matches(new File("A.pli"))).isTrue();
        assertThat(uut.matches(new File("A.PLI"))).isTrue();
        assertThat(uut.matches(new File("A.pl1"))).isTrue();
        assertThat(uut.matches(new File("A.java"))).isFalse();
        assertThat(uut.matches(new File("A.cbl"))).isFalse();
    }

    @Test
    void memberIds_normalizeAndCompose() {
        assertThat(PliMemberIds.normalize("  main ")).isEqualTo("MAIN");
        assertThat(PliMemberIds.normalize(null)).isEmpty();

        assertThat(PliMemberIds.fileBase(new File("BNKSTMTP.PLI"))).isEqualTo("BNKSTMTP");
        assertThat(PliMemberIds.fileBase(new File("bnkstmtp.pl1"))).isEqualTo("BNKSTMTP");
        assertThat(PliMemberIds.fileBase(new File("NOEXT"))).isEqualTo("NOEXT");

        assertThat(PliMemberIds.procedureId(null, "MAIN")).isEqualTo("MAIN");
        assertThat(PliMemberIds.procedureId("MAIN", "NESTED")).isEqualTo("MAIN.NESTED");

        assertThat(PliMemberIds.labelId("MAIN", "READ_LOOP")).isEqualTo("MAIN.READ_LOOP");

        assertThat(PliMemberIds.prologueId(new File("BNKSTMTP.PLI"))).isEqualTo("BNKSTMTP.PROLOGUE");
    }

    @Test
    void codeSection_fromName() {
        assertThat(PliCodeSection.fromName("header")).isEqualTo(PliCodeSection.HEADER);
        assertThat(PliCodeSection.fromName("procedure")).isEqualTo(PliCodeSection.PROCEDURE);
        assertThat(PliCodeSection.fromName("label")).isEqualTo(PliCodeSection.LABEL);
        assertThat(PliCodeSection.fromName("nope")).isEqualTo(PliCodeSection.RAW_FILE);
        assertThat(PliCodeSection.METADATA_KEY).isEqualTo("pl1_code_section");
    }
}
