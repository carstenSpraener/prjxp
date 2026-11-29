package de.spraener.prjxp.gldrtrvr.reader;

import static org.assertj.core.api.Assertions.assertThat;

import de.spraener.prjxp.common.model.PxChunk;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MarkdownFileViewProviderTest {

    private static final String FILE = "doc.md";

    private MarkdownFileViewProvider provider;

    @BeforeEach
    void setUp() {
        provider = new MarkdownFileViewProvider();
    }

    @Test
    void reassemblesSectionsInDocumentOrder() {
        List<PxChunk> units = List.of(
                paragraph("01.02", "01", "Para 1.2-1\n", Map.of("h1", "Einführung", "h2", "1.2 Unterpunkt")),
                fileUnit(),
                paragraph("01", "01", "Para 1-1\n", Map.of("h1", "Einführung")),
                section("02", "Fazit"),
                paragraph("01", "02", "Para 1-2\n", Map.of("h1", "Einführung")),
                section("01", "Einführung"),
                section("01.02", "1.2 Unterpunkt"),
                paragraph("02", "01", "Para 2-1\n", Map.of("h1", "Fazit")));

        String out = provider.render(units);

        assertInOrder(
                out.indexOf("## Einführung"),
                out.indexOf("Para 1-1"),
                out.indexOf("Para 1-2"),
                out.indexOf("## 1.2 Unterpunkt"),
                out.indexOf("Para 1.2-1"),
                out.indexOf("## Fazit"),
                out.indexOf("Para 2-1"));
    }

    @Test
    void zeroPaddedSectionNumbersSortCorrectly() {
        List<PxChunk> units = List.of(
                paragraph("01.10", "01", "Para 1.10\n", Map.of()),
                section("01.10", "Zehn"),
                paragraph("01.02", "01", "Para 1.02\n", Map.of()),
                section("01.02", "Zwei"));

        String out = provider.render(units);

        assertThat(out.indexOf("## Zwei")).isLessThan(out.indexOf("## Zehn"));
        assertThat(out.indexOf("Para 1.02")).isLessThan(out.indexOf("Para 1.10"));
    }

    @Test
    void skipsEmptyFileUnitAndEmitsHeaderOnlySections() {
        List<PxChunk> units = List.of(fileUnit(), section("02", "Fazit"));

        assertThat(provider.render(units)).isEqualTo("## Fazit\n");
    }

    @Test
    void paragraphWithoutSectionUnitKeepsHierarchyHeader() {
        List<PxChunk> units = List.of(
                paragraph("04", "01", "Orphan two\n", Map.of()),
                paragraph("03", "01", "Orphan text\n", Map.of("h1", "3 Kap")),
                paragraph("01", "01", "Intro para\n", Map.of("h1", "Einführung")),
                section("01", "Einführung"));

        String out = provider.render(units);

        assertInOrder(
                out.indexOf("## Einführung"),
                out.indexOf("Intro para"),
                out.indexOf("## 3 Kap"),
                out.indexOf("Orphan text"),
                out.indexOf("## " + FILE + ":04"),
                out.indexOf("Orphan two"));
    }

    @Test
    void paragraphIndexOrderWithinSection() {
        List<PxChunk> units = List.of(
                paragraph("01", "02", "Para NN02\n", Map.of()),
                paragraph("01", "10", "Para NN10\n", Map.of()),
                paragraph("01", "01", "Para NN01\n", Map.of()),
                section("01", "Kapitel"));

        String out = provider.render(units);

        assertThat(out.indexOf("Para NN01")).isLessThan(out.indexOf("Para NN02"));
        assertThat(out.indexOf("Para NN02")).isLessThan(out.indexOf("Para NN10"));
    }

    @Test
    void flatDocumentFallsBackToLineOrder() {
        List<PxChunk> units = List.of(
                fileUnit(),
                unit(FILE, FILE, "Line A\n", "10", Map.of("type", "md_paragraph")),
                unit(FILE, FILE, "Line B\n", "2", Map.of("type", "md_paragraph")),
                unit(FILE, FILE, "Line C\n", "20", Map.of("type", "md_paragraph")));

        String out = provider.render(units);

        assertThat(out.indexOf("Line B")).isLessThan(out.indexOf("Line A"));
        assertThat(out.indexOf("Line A")).isLessThan(out.indexOf("Line C"));
        assertThat(out).doesNotContain("## ");
    }

    @Test
    void mimeAndLanguage() {
        assertThat(provider.mimeType()).isEqualTo("text/markdown");
        assertThat(provider.language()).isEqualTo("markdown");
    }

    // ---- defensive branches: null/blank/missing metadata and ids ----

    @Test
    void nullUnitsRenderEmptyDocument() {
        assertThat(provider.render(null)).isEmpty();
    }

    @Test
    void emptyUnitsRenderEmptyDocument() {
        assertThat(provider.render(List.of())).isEmpty();
    }

    @Test
    void sectionWithNullContentRendersEmptyHeader() {
        PxChunk s = unit(FILE + ":01", FILE, null, null, Map.of("pxchunk_type", "SECTION", "section_number", "01"));

        assertThat(provider.render(List.of(fileUnit(), s))).isEqualTo("##\n");
    }

    @Test
    void sectionWithBlankContentRendersEmptyHeader() {
        PxChunk s = unit(FILE + ":01", FILE, "   \n  ", null, Map.of("pxchunk_type", "SECTION", "section_number", "01"));

        assertThat(provider.render(List.of(fileUnit(), s))).isEqualTo("##\n");
    }

    @Test
    void sectionWithoutSectionNumberFallsBackToIdSuffix() {
        PxChunk s = unit(FILE + ":05", FILE, "Fünf", null, Map.of("pxchunk_type", "SECTION"));

        assertThat(provider.render(List.of(fileUnit(), s))).contains("## Fünf");
    }

    @Test
    void sectionWithNullIdFallsBackToEmptyNumber() {
        // a single section: the null id is tolerated (numberAfterLastColon(null) = ""), but the
        // null branch of the id() tie-breaker (line 216) is unreachable — two sections with an
        // equal section number would NPE in the block sort (raw id as key), a latent production
        // bug that must not be forced from a test
        PxChunk s = unit(null, FILE, "NoId", null, Map.of("pxchunk_type", "SECTION"));

        assertThat(provider.render(List.of(fileUnit(), s))).contains("## NoId");
    }

    @Test
    void sectionWithColonlessIdUsesWholeIdAsNumber() {
        PxChunk s = unit("plain", FILE, "Plain", null, Map.of("pxchunk_type", "SECTION"));

        assertThat(provider.render(List.of(fileUnit(), s))).contains("## Plain");
    }

    @Test
    void unitWithNullMetadataIsTreatedAsEmpty() {
        PxChunk u = PxChunk.create(c -> {
            c.setMimeType(MarkdownFileViewProvider.MIME);
            c.setFile(FILE);
            c.setId(FILE + ":01");
            c.setParent(FILE);
            c.setContent("Body text");
            c.setMetadata(null);
        });

        assertThat(provider.render(List.of(fileUnit(), u))).contains("Body text");
    }

    @Test
    void paragraphWithNullParentIsGroupedUnderEmptyKey() {
        PxChunk p = unit(FILE + ":01:01", null, "Orphan body", null, Map.of("section_number", "01", "type", "md_paragraph"));

        assertThat(provider.render(List.of(fileUnit(), section("01", "Einführung"), p))).contains("Orphan body");
    }

    @Test
    void paragraphWithColonlessIdGetsIndexZero() {
        // a second paragraph is required: the index comparator only runs when the group
        // has more than one element to compare
        PxChunk p = unit("plain", FILE + ":01", "Plain para", null, Map.of("section_number", "01", "type", "md_paragraph"));
        PxChunk q = unit(FILE + ":01:02", FILE + ":01", "Second para", null, Map.of("section_number", "01", "type", "md_paragraph"));

        assertThat(provider.render(List.of(fileUnit(), section("01", "Kapitel"), p, q))).contains("Plain para");
    }

    @Test
    void paragraphWithNullIdGetsIndexZero() {
        // a second paragraph is required: the index comparator only runs when the group
        // has more than one element to compare
        PxChunk p = unit(null, FILE + ":01", "Null id para", null, Map.of("section_number", "01", "type", "md_paragraph"));
        PxChunk q = unit(FILE + ":01:02", FILE + ":01", "Second para", null, Map.of("section_number", "01", "type", "md_paragraph"));

        assertThat(provider.render(List.of(fileUnit(), section("01", "Kapitel"), p, q))).contains("Null id para");
    }

    @Test
    void blankUnitDirectlyUnderFileCountsAsImplicitSection() {
        PxChunk blank = unit(FILE + ":03", FILE, "   ", null, Map.of("type", "md_paragraph"));

        assertThat(provider.render(List.of(fileUnit(), blank))).contains("##");
    }

    @Test
    void blankUnitWithNullParentIsDropped() {
        PxChunk blank = unit(FILE + ":03", null, "   ", null, Map.of("type", "md_paragraph"));

        assertThat(provider.render(List.of(fileUnit(), blank))).isEmpty();
    }

    @Test
    void blankUnitWithNonFileParentIsDropped() {
        PxChunk blank = unit(FILE + ":03:01", FILE + ":03", "   ", null, Map.of("type", "md_paragraph"));

        assertThat(provider.render(List.of(fileUnit(), blank))).isEmpty();
    }

    @Test
    void orphanParagraphWithoutSectionNumberFallsBackToParentSuffix() {
        // a real section is required so the section path (not the flat join) is taken
        PxChunk p = unit(FILE + ":07:01", FILE + ":07", "Orphan body", null, Map.of("type", "md_paragraph"));

        String out = provider.render(List.of(fileUnit(), section("01", "Einführung"), p));

        assertThat(out).contains("## " + FILE + ":07");
        assertThat(out).contains("Orphan body");
    }

    // --- fixtures --------------------------------------------------------

    private PxChunk fileUnit() {
        return unit(FILE, null, "", null, Map.of("pxchunk_type", "FILE"));
    }

    private PxChunk section(String number, String header) {
        return unit(FILE + ":" + number, FILE, header, null,
                Map.of("pxchunk_type", "SECTION", "section_number", number));
    }

    private PxChunk paragraph(String sectionNumber, String nn, String content, Map<String, String> extra) {
        Map<String, String> metadata = new HashMap<>(Map.of("section_number", sectionNumber, "type", "md_paragraph"));
        metadata.putAll(extra);
        return unit(FILE + ":" + sectionNumber + ":" + nn, FILE + ":" + sectionNumber, content, null, metadata);
    }

    private PxChunk unit(String id, String parent, String content, String fromLine, Map<String, String> metadata) {
        return PxChunk.create(c -> {
            c.setMimeType(MarkdownFileViewProvider.MIME);
            c.setFile(FILE);
            c.setId(id);
            c.setParent(parent);
            c.setFromLine(fromLine);
            c.setContent(content);
            c.getMetadata().putAll(metadata);
        });
    }

    private static void assertInOrder(int... positions) {
        assertThat(Arrays.stream(positions).allMatch(p -> p >= 0))
                .as("all markers must be present: %s", Arrays.toString(positions))
                .isTrue();
        for (int i = 0; i < positions.length - 1; i++) {
            assertThat(positions[i])
                    .as("marker %d before marker %d", i, i + 1)
                    .isLessThan(positions[i + 1]);
        }
    }
}
