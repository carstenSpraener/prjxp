package de.spraener.prjxp.lpjcl;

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

class JclCodeChunkerTest {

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

    private static PxChunk byId(List<PxChunk> chunks, String id) {
        return chunks.stream().filter(c -> c.getId().equals(id)).findFirst().orElse(null);
    }

    private static String section(PxChunk c) {
        return c.getMetadata().get(JclCodeSection.METADATA_KEY);
    }

    // ------------------------------------------------------------------ tiling

    private static void assertTilesFile(List<PxChunk> chunks, File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        assertTilesFile(chunks, fileLines(f), content);
    }

    /**
     * Reassembles the file from the chunks: member units (step/procStep) place their content
     * lines 1:1 onto their line range; frame units (job/proc/rawFile) fill exactly the lines
     * their range does not already contain. Parts of one logical unit are unsplit first. The
     * result must equal the file line-for-line (line count and content, byte-for-byte).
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
        return JclCodeSection.JOB.getName().equals(s)
                || JclCodeSection.PROC.getName().equals(s)
                || JclCodeSection.RAW_FILE.getName().equals(s);
    }

    // ------------------------------------------------------------------ CardDemo.jcl

    @Test
    void cardDemo_emitsFrameAndSteps() {
        List<PxChunk> chunks = chunk(fixture("CardDemo.jcl"));

        assertThat(chunks).extracting(PxChunk::getId).containsExactlyInAnyOrder(
                "CardDemo.jcl:BNKSTMTC",
                "CardDemo.jcl:BNKSTMTC.BNKCSTMT", "CardDemo.jcl:BNKSTMTC.BNKUPDTE",
                "CardDemo.jcl:BNKSTMTC.BNKREPORT");
        assertThat(chunks).extracting(PxChunk::getId).doesNotHaveDuplicates();

        PxChunk frame = byId(chunks, "CardDemo.jcl:BNKSTMTC");
        assertThat(frame).isNotNull();
        assertThat(section(frame)).isEqualTo("job");
        assertThat(frame.getParent()).isNull();
        assertThat(frame.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("BNKSTMTC");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("job");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_FQN)).isEqualTo("BNKSTMTC");
        assertThat(frame.getEmbeddingPrefix()).isEqualTo("BNKSTMTC");
        assertThat(frame.getFromLine()).isEqualTo("1");
        assertThat(frame.getToLine()).isEqualTo("14");
        // the frame keeps the comment and the JOB card, but never the EXEC lines
        assertThat(frame.getContent()).contains("BNKSTMTC JOB");
        assertThat(frame.getContent()).doesNotContain("EXEC");
    }

    @Test
    void cardDemo_execLineAppearsInStepOnly() {
        List<PxChunk> chunks = chunk(fixture("CardDemo.jcl"));

        PxChunk frame = byId(chunks, "CardDemo.jcl:BNKSTMTC");
        assertThat(frame.getContent()).as("frame must not contain the EXEC line")
                .doesNotContain("BNKCSTMT EXEC");

        PxChunk step = byId(chunks, "CardDemo.jcl:BNKSTMTC.BNKCSTMT");
        assertThat(step).isNotNull();
        assertThat(section(step)).isEqualTo("step");
        assertThat(step.getParent()).isEqualTo("BNKSTMTC");
        assertThat(step.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("BNKSTMTC.BNKCSTMT");
        assertThat(step.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("step");
        assertThat(step.getMetadata().get(SymbolMetadata.SYMBOL_CONTAINER_FQN)).isEqualTo("BNKSTMTC");
        assertThat(step.getMetadata().get(SymbolMetadata.SYMBOL_NAME)).isEqualTo("BNKCSTMT");
        assertThat(step.getMetadata().get(SymbolMetadata.SYMBOL_SIGNATURE_HASH)).isNotBlank();
        assertThat(step.getEmbeddingPrefix()).isEqualTo("BNKSTMTC");
        // the step owns the EXEC line, its DDs and the inline SYSIN payload
        assertThat(step.getContent()).contains("BNKCSTMT EXEC PGM=IKJEFT01");
        assertThat(step.getContent()).contains("SYSTSIN");
        assertThat(step.getContent()).contains("CARD 0001/");
        assertThat(step.getContent()).contains("SELECT * FROM TACACCOUNTS;");
        assertThat(step.getFromLine()).isEqualTo("3"); // 1-based EXEC line
        assertThat(step.getToLine()).isEqualTo("8");  // 1-based last line of the step
    }

    @Test
    void cardDemo_tilesFile() throws IOException {
        File f = fixture("CardDemo.jcl");
        assertTilesFile(chunk(f), f);
    }

    // ------------------------------------------------------------------ Proc.prc

    @Test
    void proc_emitsProcFrameAndProcStep() throws IOException {
        File f = fixture("Proc.prc");
        List<PxChunk> chunks = chunk(f);

        assertThat(chunks).extracting(PxChunk::getId).containsExactlyInAnyOrder(
                "Proc.prc:REPROC", "Proc.prc:REPROC.REPCOPY");

        PxChunk frame = byId(chunks, "Proc.prc:REPROC");
        assertThat(section(frame)).isEqualTo("proc");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("proc");
        assertThat(frame.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("REPROC");
        // the frame keeps the PROC card and the PEND line, not the step
        assertThat(frame.getContent()).contains("REPROC");
        assertThat(frame.getContent()).contains("PEND");
        assertThat(frame.getContent()).doesNotContain("REPCOPY EXEC");

        PxChunk step = byId(chunks, "Proc.prc:REPROC.REPCOPY");
        assertThat(section(step)).isEqualTo("procStep");
        assertThat(step.getParent()).isEqualTo("REPROC");
        assertThat(step.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("REPROC.REPCOPY");

        assertTilesFile(chunks, f);
    }

    // ------------------------------------------------------------------ Symbolic.jcl

    @Test
    void symbolic_tilesFile() throws IOException {
        File f = fixture("Symbolic.jcl");
        assertTilesFile(chunk(f), f);
    }

    // ------------------------------------------------------------------ edge cases

    @Test
    void fileWithoutContainer_fallsBackToRawFile(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("NoJob.jcl").toFile();
        String content = "//* just a comment\nsome payload\n";
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);

        List<PxChunk> chunks = new JclCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1);
        PxChunk c = chunks.get(0);
        assertThat(c.getId()).isEqualTo(f.getAbsolutePath());
        assertThat(c.getMetadata().get(JclCodeSection.METADATA_KEY)).isEqualTo("rawFile");
        assertThat(c.getMetadata()).doesNotContainKey(GraphMetadata.GRAPH_NODE);
        assertThat(c.getContent()).isEqualTo(content);
        assertThat(c.getFromLine()).isEqualTo("1");
        assertThat(c.getToLine()).isEqualTo("2");
    }

    @Test
    void emptyFile_yieldsEmptyRawFileChunk(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Empty.jcl").toFile();
        Files.writeString(f.toPath(), "", StandardCharsets.UTF_8);

        List<PxChunk> chunks = new JclCodeChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1);
        assertThat(chunks.get(0).getId()).isEqualTo(f.getAbsolutePath());
        assertThat(chunks.get(0).getContent()).isEmpty();
    }

    @Test
    void fileWithoutTrailingNewline_keepsRealLineCount(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("NoNewline.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n//S1 EXEC PGM=A", StandardCharsets.UTF_8);

        List<PxChunk> chunks = new JclCodeChunker().chunk(f).toList();

        PxChunk frame = byId(chunks, "NoNewline.jcl:MYJOB");
        assertThat(frame.getToLine()).isEqualTo("2"); // 2 real lines, no phantom
        assertTilesFile(chunks, f);
    }

    @Test
    void fileWithTrailingBlankLine_tilesFile(@TempDir Path tempDir) throws IOException {
        // Regression: the reader already drops the trailing empty split element; stripping it a
        // second time in the chunker removed a real blank line and desynced content from ranges.
        File f = tempDir.resolve("TrailingBlank.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n//S1 EXEC PGM=A\n\n", StandardCharsets.UTF_8);

        List<PxChunk> chunks = new JclCodeChunker().chunk(f).toList();

        PxChunk step = byId(chunks, "TrailingBlank.jcl:MYJOB.S1");
        assertThat(step).isNotNull();
        assertThat(step.getFromLine()).isEqualTo("2");
        assertThat(step.getToLine()).isEqualTo("3"); // the trailing blank line belongs to the step
        assertTilesFile(chunks, f);
    }

    @Test
    void duplicateStepNames_getDisambiguatedIds(@TempDir Path tempDir) throws IOException {
        // Legacy JCL may repeat a step name; the first keeps it, later ones get a -N suffix.
        File f = tempDir.resolve("DupSteps.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n//S1 EXEC PGM=A\n//S1 EXEC PGM=B\n", StandardCharsets.UTF_8);

        List<PxChunk> chunks = new JclCodeChunker().chunk(f).toList();

        PxChunk first = byId(chunks, "DupSteps.jcl:MYJOB.S1");
        PxChunk second = byId(chunks, "DupSteps.jcl:MYJOB.S1-2");
        assertThat(first).as("first S1 step").isNotNull();
        assertThat(second).as("second S1 step").isNotNull();
        assertThat(chunks).extracting(PxChunk::getId).doesNotHaveDuplicates();
        assertThat(first.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("MYJOB.S1");
        assertThat(second.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("MYJOB.S1-2");
        assertThat(second.getParent()).isEqualTo("MYJOB");

        assertTilesFile(chunks, f);
    }

    @Test
    void largeJob_yieldsMultiPartFrameWithSameId(@TempDir Path tempDir) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("//BIGJOB JOB (001),RUN\n");
        for (int i = 0; i < 100; i++) {
            sb.append("//* filler comment line ").append(i).append('\n');
        }
        sb.append("//S1 EXEC PGM=A\n");
        File f = tempDir.resolve("BigJob.jcl").toFile();
        Files.writeString(f.toPath(), sb.toString(), StandardCharsets.UTF_8);

        List<PxChunk> chunks = new JclCodeChunker().chunk(f).toList();
        List<PxChunk> frameParts = chunks.stream()
                .filter(c -> "BigJob.jcl:BIGJOB".equals(c.getId())).toList();

        assertThat(frameParts.size()).isGreaterThan(1);
        assertThat(frameParts).allSatisfy(c -> {
            assertThat(c.getTotal()).as("total").isEqualTo(frameParts.size());
            assertThat(c.getParent()).isNull();
            assertThat(c.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("BIGJOB");
        });
        assertThat(frameParts.stream().map(PxChunk::getPart).toList())
                .containsExactlyElementsOf(IntStream.range(0, frameParts.size()).boxed().toList());

        assertTilesFile(chunks, f);
    }

    @Test
    void matches_jclExtensionsCaseInsensitive() {
        JclCodeChunker uut = new JclCodeChunker();
        assertThat(uut.matches(new File("A.jcl"))).isTrue();
        assertThat(uut.matches(new File("A.JCL"))).isTrue();
        assertThat(uut.matches(new File("A.prc"))).isTrue();
        assertThat(uut.matches(new File("A.proc"))).isTrue();
        assertThat(uut.matches(new File("A.cbl"))).isFalse();
        assertThat(uut.matches(new File("A.java"))).isFalse();
    }

    @Test
    void packFindPxChunkers_returnsExactlyOneChunkerPerClaimedExtension() {
        JclLanguagePack pack = new JclLanguagePack();
        for (String name : List.of("A.jcl", "A.JCL", "a.prc", "a.proc")) {
            assertThat(pack.findPxChunkers(new File(name)))
                    .as(name).hasSize(1);
        }
        for (String name : List.of("A.java", "A.txt", "A.jc", "A")) {
            assertThat(pack.findPxChunkers(new File(name)))
                    .as(name).isEmpty();
        }
        Stream<PxChunker> jcl = pack.findPxChunkers(new File("A.jcl"));
        assertThat(jcl).element(0).isInstanceOf(JclCodeChunker.class);
    }

    // ------------------------------------------------------------------ ids & section

    @Test
    void memberIds_normalizeAndCompose() {
        assertThat(JclMemberIds.normalize("  bnkstmtp ")).isEqualTo("BNKSTMTP");
        assertThat(JclMemberIds.normalize("\"BNKSTMTP\"")).isEqualTo("BNKSTMTP");
        assertThat(JclMemberIds.normalize("'BNKSTMTP'")).isEqualTo("BNKSTMTP");
        assertThat(JclMemberIds.normalize(null)).isEmpty();

        assertThat(JclMemberIds.fileBase(new File("BNKSTMTP.JCL"))).isEqualTo("BNKSTMTP");
        assertThat(JclMemberIds.fileBase(new File("bnkstmt.jcl"))).isEqualTo("BNKSTMT");
        assertThat(JclMemberIds.fileBase(new File("NOEXT"))).isEqualTo("NOEXT");

        assertThat(JclMemberIds.stepId("BNKSTMTC", "BNKCSTMT")).isEqualTo("BNKSTMTC.BNKCSTMT");
    }

    @Test
    void codeSection_fromName() {
        assertThat(JclCodeSection.fromName("job")).isEqualTo(JclCodeSection.JOB);
        assertThat(JclCodeSection.fromName("procStep")).isEqualTo(JclCodeSection.PROC_STEP);
        assertThat(JclCodeSection.fromName("nope")).isEqualTo(JclCodeSection.RAW_FILE);
        assertThat(JclCodeSection.JOB.getName()).isEqualTo("job");
        assertThat(JclCodeSection.METADATA_KEY).isEqualTo("jcl_code_section");
    }
}
