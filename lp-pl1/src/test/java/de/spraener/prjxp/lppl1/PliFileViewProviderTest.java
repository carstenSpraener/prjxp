package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.model.PxChunk;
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

class PliFileViewProviderTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/pli/" + name);
    }

    private static String[] fileLines(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] lines = content.split("\r\n|\r|\n", -1);
        if (lines.length > 0 && lines[lines.length - 1].isEmpty()) {
            lines = Arrays.copyOf(lines, lines.length - 1);
        }
        return lines;
    }

    /**
     * Every non-blank source line must appear exactly once in the rendered document (the
     * heading/fence scaffolding is ignored). Blank lines are skipped because the document view
     * joins content lines and blank lines carry no distinguishing text.
     */
    private static void assertLossless(String rendered, String[] fileLines) {
        Map<String, Long> renderedCounts = rendered.lines()
                .filter(l -> !l.isBlank())
                .collect(Collectors.groupingBy(l -> l, Collectors.counting()));
        for (String line : fileLines) {
            if (line.isBlank()) {
                continue;
            }
            assertThat(renderedCounts.getOrDefault(line, 0L))
                    .as("line %s appears exactly once", line)
                    .isEqualTo(1L);
        }
    }

    @Test
    void mainPl1_losslessRendering() throws IOException {
        File f = fixture("Main.pli");
        List<PxChunk> chunks = new PliCodeChunker().chunk(f).toList();

        String rendered = new PliFileViewProvider().render(chunks);

        assertThat(rendered).isNotEmpty();
        assertLossless(rendered, fileLines(f));
        // the document view uses a heading and a ```pli fence per unit
        assertThat(rendered).contains("## Main.pli:MAIN\n\n```pli\n");
        assertThat(rendered).contains("## Main.pli:MAIN.NESTED\n\n```pli\n");
    }

    @Test
    void mainPl1_nestedSplicedIntoOuter() throws IOException {
        File f = fixture("Main.pli");
        List<PxChunk> chunks = new PliCodeChunker().chunk(f).toList();

        String rendered = new PliFileViewProvider().render(chunks);

        // the nested procedure is rendered (spliced) inside the outer frame, not dropped
        assertThat(rendered).contains("NESTED: PROCEDURE (R);");
        assertThat(rendered).contains("END NESTED;");
        // and the outer frame's own lines are present
        assertThat(rendered).contains("MAIN: PROCEDURE OPTIONS(MAIN);");
        assertThat(rendered).contains("END MAIN;");
    }

    @Test
    void emptyList_rendersEmptyString() {
        assertThat(new PliFileViewProvider().render(List.of())).isEmpty();
        assertThat(new PliFileViewProvider().render(null)).isEmpty();
    }

    @Test
    void mimeTypeAndLanguage() {
        PliFileViewProvider uut = new PliFileViewProvider();
        assertThat(uut.mimeType()).isEqualTo("text/x-pl1-code");
        assertThat(uut.language()).isEqualTo("pli");
    }

    @Test
    void orphanMember_appendedWithHeading() {
        // a top-level frame MAIN, plus a nested member whose parent (OTHER) is not among the
        // units: the orphan is appended with its own heading, never dropped
        PxChunk frame = PxChunk.create(c -> {
            c.setId("MAIN");
            c.setParent(null);
            c.setMimeType(PliCodeChunker.PLI_CODE_MIME_TYPE);
            c.setContent("MAIN: PROCEDURE;\nEND MAIN;\n");
            c.setPart(0);
            c.setTotal(1);
            c.setFromLine("1");
            c.setToLine("2");
            c.getMetadata().put(PliCodeSection.METADATA_KEY, "procedure");
        });
        PxChunk orphan = PxChunk.create(c -> {
            c.setId("OTHER.NESTED");
            c.setParent("OTHER");
            c.setMimeType(PliCodeChunker.PLI_CODE_MIME_TYPE);
            c.setContent("NESTED: PROCEDURE;\nEND NESTED;\n");
            c.setPart(0);
            c.setTotal(1);
            c.setFromLine("5");
            c.setToLine("6");
            c.getMetadata().put(PliCodeSection.METADATA_KEY, "procedure");
        });

        String rendered = new PliFileViewProvider().render(List.of(frame, orphan));

        assertThat(rendered).contains("## MAIN");
        assertThat(rendered).contains("## OTHER.NESTED");
        assertThat(rendered).contains("NESTED: PROCEDURE;");
    }

    @Test
    void singleMemberNoFrames_degradedFallbackKeepsContent() {
        // only a member, no frames at all → the degraded fallback joins the content (no heading)
        PxChunk nested = PxChunk.create(c -> {
            c.setId("MAIN.NESTED");
            c.setParent("MAIN");
            c.setMimeType(PliCodeChunker.PLI_CODE_MIME_TYPE);
            c.setContent("NESTED: PROCEDURE;\nEND NESTED;\n");
            c.setPart(0);
            c.setTotal(1);
            c.setFromLine("5");
            c.setToLine("6");
            c.getMetadata().put(PliCodeSection.METADATA_KEY, "procedure");
        });

        String rendered = new PliFileViewProvider().render(List.of(nested));

        // the content is preserved (not dropped), via the degraded fallback
        assertThat(rendered).contains("NESTED: PROCEDURE;");
        assertThat(rendered).contains("END NESTED;");
    }

    @Test
    void noFrames_degradedFallbackJoinsUnits() {
        // only members (labels), no frames → the degraded fallback joins the unit contents
        PxChunk a = PxChunk.create(c -> {
            c.setId("MAIN.L1");
            c.setParent("MAIN");
            c.setMimeType(PliCodeChunker.PLI_CODE_MIME_TYPE);
            c.setContent("line-a\n");
            c.setPart(0);
            c.setTotal(1);
            c.setFromLine("1");
            c.setToLine("1");
            c.getMetadata().put(PliCodeSection.METADATA_KEY, "label");
        });
        PxChunk b = PxChunk.create(c -> {
            c.setId("MAIN.L2");
            c.setParent("MAIN");
            c.setMimeType(PliCodeChunker.PLI_CODE_MIME_TYPE);
            c.setContent("line-b\n");
            c.setPart(0);
            c.setTotal(1);
            c.setFromLine("2");
            c.setToLine("2");
            c.getMetadata().put(PliCodeSection.METADATA_KEY, "label");
        });

        String rendered = new PliFileViewProvider().render(List.of(b, a));

        assertThat(rendered).contains("line-a");
        assertThat(rendered).contains("line-b");
        // in fromLine order
        assertThat(rendered.indexOf("line-a")).isLessThan(rendered.indexOf("line-b"));
    }
}
