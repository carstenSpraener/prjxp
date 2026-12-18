package de.spraener.prjxp.lpcobol;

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

class CobolBmsChunkerTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/cobol/" + name);
    }

    private static String[] fileLines(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] lines = content.split("\r\n|\r|\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty()) {
            lines = Arrays.copyOf(lines, lines.length - 1);
        }
        return lines;
    }

    private static List<PxChunk> chunk(File f) {
        return new CobolBmsChunker().chunk(f).toList();
    }

    private static PxChunk byId(List<PxChunk> chunks, String id) {
        return chunks.stream().filter(c -> c.getId().equals(id)).findFirst().orElse(null);
    }

    private static String section(PxChunk c) {
        return c.getMetadata().get(CobolCodeSection.METADATA_KEY);
    }

    /**
     * Reassembles the file from the chunks: map units place their content lines 1:1 onto
     * their line range; the mapset frame fills exactly the lines its range does not
     * already contain. Parts of one logical unit are unsplit first. The result must
     * equal the file line-for-line (line count and content, byte-for-byte).
     */
    private static void assertTilesFile(List<PxChunk> chunks, File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] fileLines = fileLines(f);
        Map<String, List<PxChunk>> units = new LinkedHashMap<>();
        for (PxChunk c : chunks) {
            units.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(c);
        }
        String[] result = new String[fileLines.length];
        // maps first, the mapset frame last: the frame fills exactly the lines the maps do not claim
        List<List<PxChunk>> ordered = new ArrayList<>(units.values());
        ordered.sort(Comparator.comparingInt(u ->
                CobolCodeSection.BMS_MAPSET.getName().equals(section(u.get(0))) ? 1 : 0));
        for (List<PxChunk> unit : ordered) {
            unit.sort(Comparator.comparingInt(PxChunk::getPart));
            int from = Integer.parseInt(unit.get(0).getFromLine()) - 1;
            int to = Integer.parseInt(unit.get(unit.size() - 1).getToLine()) - 1;
            String unitContent = new ContentSplitter(1, 0).unsplit(unit);
            String[] lines = unitContent.split("\n", -1);
            assertThat(lines[lines.length - 1])
                    .as("trailing newline of %s", unit.get(0).getId()).isEmpty();
            lines = Arrays.copyOf(lines, lines.length - 1);
            boolean frame = CobolCodeSection.BMS_MAPSET.getName().equals(section(unit.get(0)));
            if (frame) {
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
                assertThat(lines.length).as("map %s line count", unit.get(0).getId())
                        .isEqualTo(to - from + 1);
                for (int i = from; i <= to; i++) {
                    assertThat(result[i]).as("line %d claimed by two chunks", i + 1).isNull();
                    result[i] = lines[i - from];
                }
            }
        }
        assertThat(result).as("reassembled file").isEqualTo(fileLines);
        String trailing = content.endsWith("\n") ? "\n" : "";
        assertThat(String.join("\n", result) + trailing)
                .as("reassembled content").isEqualTo(content);
    }

    @Test
    void simpleBms_emitsMapsetFrameAndTwoMaps() {
        List<PxChunk> chunks = chunk(fixture("Simple.bms"));

        assertThat(chunks).extracting(PxChunk::getId).containsExactlyInAnyOrder(
                "Simple.bms:COTRTLI", "Simple.bms:COTRTLI.CTRTLIA", "Simple.bms:COTRTLI.CTRTLIB");
        assertThat(chunks).extracting(PxChunk::getId).doesNotHaveDuplicates();

        PxChunk frame = byId(chunks, "Simple.bms:COTRTLI");
        assertThat(frame).isNotNull();
        assertThat(section(frame)).isEqualTo("bmsMapset");
        assertThat(frame.getParent()).isNull();
        assertThat(frame.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("COTRTLI");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("bmsMapset");
        assertThat(frame.getMetadata().get(SymbolMetadata.SYMBOL_NAME)).isEqualTo("COTRTLI");
        assertThat(frame.getEmbeddingPrefix()).isEqualTo("COTRTLI");
        // the frame keeps the DFHMSD header, its continuations and the final DFHMSD
        assertThat(frame.getContent()).contains("COTRTLI DFHMSD,");
        assertThat(frame.getContent()).contains("TYPE=FINAL");
        assertThat(frame.getContent()).doesNotContain("DFHMDI");

        for (String nameId : List.of("COTRTLI.CTRTLIA", "COTRTLI.CTRTLIB")) {
            String chunkId = "Simple.bms:" + nameId;
            PxChunk map = byId(chunks, chunkId);
            assertThat(map).as(chunkId).isNotNull();
            assertThat(section(map)).isEqualTo("bmsMap");
            assertThat(map.getParent()).isEqualTo("COTRTLI");
            assertThat(map.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo(nameId);
            assertThat(map.getMetadata().get(SymbolMetadata.SYMBOL_TYPE)).isEqualTo("bmsMap");
            assertThat(map.getMetadata().get(SymbolMetadata.SYMBOL_NAME))
                    .isEqualTo(nameId.substring(nameId.indexOf('.') + 1));
            assertThat(map.getEmbeddingPrefix()).isEqualTo("COTRTLI");
            assertThat(map.getContent().lines().findFirst().orElse(""))
                    .as("map content starts with DFHMDI").contains("DFHMDI");
        }
    }

    @Test
    void simpleBms_tilesFile() throws IOException {
        File f = fixture("Simple.bms");
        assertTilesFile(chunk(f), f);
    }

    @Test
    void mapsetWithoutDfhmsd_fallsBackToFileBase(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("MyMap.bms").toFile();
        Files.writeString(f.toPath(),
                "      MAP1 DFHMDI,\n"
                        + "                MAPTYPE=INOUT\n"
                        + "      01 01 DFHMDF, NAME=F1, AREA=INPUT, LINE=01, COLUMN=01\n",
                StandardCharsets.UTF_8);

        List<PxChunk> chunks = new CobolBmsChunker().chunk(f).toList();

        assertThat(chunks).hasSize(1); // all lines belong to the map: no frame
        PxChunk map = chunks.get(0);
        assertThat(map.getId()).isEqualTo("MyMap.bms:MYMAP.MAP1");
        assertThat(map.getMetadata().get(GraphMetadata.GRAPH_NODE)).isEqualTo("MYMAP.MAP1");
    }

    @Test
    void mapWithoutDfhmdf_runsThroughMapEnd(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("NoField.bms").toFile();
        Files.writeString(f.toPath(),
                "      SET1 DFHMSD,\n"
                        + "      MAP1 DFHMDI,\n"
                        + "                MAPTYPE=INOUT\n"
                        + "      SET1 DFHMSD,\n"
                        + "                TYPE=FINAL\n",
                StandardCharsets.UTF_8);

        List<PxChunk> chunks = new CobolBmsChunker().chunk(f).toList();

        PxChunk map = byId(chunks, "NoField.bms:SET1.MAP1");
        assertThat(map).isNotNull();
        assertThat(map.getFromLine()).isEqualTo("2");
        assertThat(map.getToLine()).isEqualTo("3"); // through the map end, no DFHMDF
        assertThat(map.getContent()).contains("MAPTYPE=INOUT");

        PxChunk frame = byId(chunks, "NoField.bms:SET1");
        assertThat(frame).isNotNull();
        assertThat(frame.getContent()).contains("SET1 DFHMSD,");
        assertThat(frame.getContent()).contains("TYPE=FINAL");
        assertThat(frame.getContent()).doesNotContain("DFHMDI");

        assertTilesFile(chunks, f);
    }

    @Test
    void matches_bmsExtensionCaseInsensitive() {
        CobolBmsChunker uut = new CobolBmsChunker();
        assertThat(uut.matches(new File("A.bms"))).isTrue();
        assertThat(uut.matches(new File("A.BMS"))).isTrue();
        assertThat(uut.matches(new File("A.cbl"))).isFalse();
        assertThat(uut.matches(new File("A.bm"))).isFalse();
    }
}
