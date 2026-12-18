package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.retrieval.SearchParams;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class CobolRetrieverTest {

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private static PxChunk cobol(String id, String section, String parent, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType("text/x-cobol-code");
            c.setPart(0);
            c.setTotal(1);
            c.setContent(content);
            c.getMetadata().put(CobolCodeSection.METADATA_KEY, section);
        });
    }

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private static PxChunk part(String id, String section, String parent, int part, int total, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType("text/x-cobol-code");
            c.setPart(part);
            c.setTotal(total);
            c.setOverlap(0);
            c.setContent(content);
            c.getMetadata().put(CobolCodeSection.METADATA_KEY, section);
        });
    }

    private static PxChunk programFrame() {
        return cobol("TACARA", "program", null, "PROGRAM-ID. TACARA.\nIDENTIFICATION DIVISION.\n");
    }

    private static PxChunk paragraph() {
        return cobol("TACARA.MAIN", "paragraph", "TACARA", "MAIN.\n    CONTINUE.\n");
    }

    private static PxChunk record() {
        return cobol("TACARA.TAC-RECORD", "record", "TACARA", "01  TAC-RECORD.\n");
    }

    private static PxChunk copybookFrame() {
        return cobol("TACREC", "copybook", null, "77  TAC-CONST PIC X VALUE 'X'.\n");
    }

    private static PxChunk copybookRecord() {
        return cobol("TACREC.TAC-RECORD", "copybookRecord", "TACREC", "01  TAC-RECORD.\n");
    }

    private static PxChunk bmsMapsetFrame() {
        return cobol("COTRTLI", "bmsMapset", null, "COTRTLI DFHMSD,\n");
    }

    private static PxChunk bmsMap() {
        return cobol("COTRTLI.CTRTLIA", "bmsMap", "COTRTLI", "CTRTLIA DFHMDI,\n");
    }

    private static InMemoryChunkDao fullDao() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("TACARA", programFrame());
        dao.put("TACARA.MAIN", paragraph());
        dao.put("TACARA.TAC-RECORD", record());
        dao.put("TACREC", copybookFrame());
        dao.put("TACREC.TAC-RECORD", copybookRecord());
        dao.put("COTRTLI", bmsMapsetFrame());
        dao.put("COTRTLI.CTRTLIA", bmsMap());
        return dao;
    }

    private static CobolRetriever retriever(InMemoryChunkDao dao) {
        return new CobolRetriever(new TestChunkDaoProvider(dao));
    }

    private static SearchParams params(int maxResult, int maxContentLength) {
        SearchParams p = new SearchParams(maxResult, 0.0);
        p.setMaxContentLength(maxContentLength);
        return p;
    }

    private static long countSections(String text) {
        long n = 0;
        int i = 0;
        while ((i = text.indexOf("=== ", i)) >= 0) {
            n++;
            i += 4;
        }
        return n;
    }

    // ------------------------------------------------------------------
    // Filtering / grouping / combining
    // ------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    void filtersNonCobolChunks() {
        PxChunk javaChunk = PxChunk.create(c -> {
            c.setId("com/example/Foo");
            c.setMimeType("text/x-java");
            c.setContent("class Foo {}\n");
        });
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(programFrame(), 0.9),
                new ScoredChunk(javaChunk, 0.95));
        CobolRetriever r = retriever(fullDao());

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(8, 50000));
        assertThat(prompt.toString()).doesNotContain("class Foo");

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).extracting(SearchHit::chunkId).doesNotContain("com/example/Foo");
        assertThat(hits).hasSize(1);
    }

    @Test
    void ignoresNullChunkAndNullId() {
        List<ScoredChunk> chunks = Arrays.asList(
                null,
                new ScoredChunk(null, 0.9),
                new ScoredChunk(programFrame(), 0.9));
        CobolRetriever r = retriever(fullDao());

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("TACARA");
    }

    @Test
    void groupsById_bestScore() {
        PxChunk high = cobol("TACARA", "program", null, "PROGRAM-ID. TACARA.\nHIGH\n");
        PxChunk low = cobol("TACARA", "program", null, "PROGRAM-ID. TACARA.\nLOW\n");
        List<ScoredChunk> chunks = List.of(new ScoredChunk(low, 0.7), new ScoredChunk(high, 0.9));
        CobolRetriever r = retriever(fullDao());

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(8, 50000));
        assertThat(countSections(prompt.toString())).isEqualTo(1);
        assertThat(prompt.toString()).contains("HIGH").doesNotContain("LOW");

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).score()).isEqualTo(0.9);
        assertThat(hits.get(0).snippet()).contains("HIGH").doesNotContain("LOW");
    }

    @Test
    void combinesPartsFromHitSet() {
        PxChunk p0 = part("TACARA.MAIN", "paragraph", "TACARA", 0, 2, "MAIN.\n");
        PxChunk p1 = part("TACARA.MAIN", "paragraph", "TACARA", 1, 2, "    MOVE 'X' TO WS.\n");
        CobolRetriever r = retriever(new InMemoryChunkDao()); // empty dao: no enrichment

        List<ScoredChunk> chunks = List.of(new ScoredChunk(p0, 0.9), new ScoredChunk(p1, 0.8));
        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("TACARA.MAIN");
        assertThat(hits.get(0).snippet()).contains("MAIN.");
        assertThat(hits.get(0).snippet()).contains("MOVE 'X' TO WS.");
    }

    @Test
    void combinesPartsViaDao_whenMissing() {
        PxChunk p0 = part("TACARA.MAIN", "paragraph", "TACARA", 0, 2, "MAIN.\n");
        PxChunk p1 = part("TACARA.MAIN", "paragraph", "TACARA", 1, 2, "    MOVE 'X' TO WS.\n");
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("TACARA.MAIN", p0, p1); // both parts in the dao, but not the parent
        CobolRetriever r = retriever(dao);

        // only part 0 in the input; part 1 must be fetched via dao.findById
        List<ScoredChunk> chunks = List.of(new ScoredChunk(p0, 0.9));
        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).snippet()).contains("MAIN.");
        assertThat(hits.get(0).snippet()).contains("MOVE 'X' TO WS.");
    }

    @Test
    void sortedByScoreDescThenIdAsc() {
        CobolRetriever r = retriever(new InMemoryChunkDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(cobol("TACARA", "program", null, "A\n"), 0.5),
                new ScoredChunk(cobol("TACREC", "copybook", null, "B\n"), 0.9),
                new ScoredChunk(cobol("COTRTLI", "bmsMapset", null, "C\n"), 0.7));

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).extracting(SearchHit::chunkId)
                .containsExactly("TACREC", "COTRTLI", "TACARA");

        // equal scores fall back to id ascending
        List<SearchHit> tied = r.retrieveSearchHits("proj", List.of(
                new ScoredChunk(cobol("BBB", "program", null, "B\n"), 0.5),
                new ScoredChunk(cobol("AAA", "program", null, "A\n"), 0.5)));
        assertThat(tied).extracting(SearchHit::chunkId).containsExactly("AAA", "BBB");
    }

    // ------------------------------------------------------------------
    // Enrichment
    // ------------------------------------------------------------------

    @Test
    void enrichesParagraphWithProgramFrame() {
        CobolRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(paragraph(), 0.9));

        String text = r.buildPromptForFindings("proj", chunks, params(8, 50000)).toString();
        int marker = text.indexOf("* enclosing program: TACARA");
        int frame = text.indexOf("PROGRAM-ID. TACARA.");
        int para = text.indexOf("MAIN.");
        assertThat(marker).as("parent marker").isGreaterThanOrEqualTo(0);
        assertThat(marker).isLessThan(frame);
        assertThat(frame).isLessThan(para);

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).source()).isEqualTo("cobol");
        assertThat(hits.get(0).snippet()).contains("* enclosing program: TACARA");
    }

    @Test
    void enrichesRecordWithProgramFrame() {
        CobolRetriever r = retriever(fullDao());
        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(record(), 0.9)),
                params(8, 50000)).toString();
        assertThat(text).contains("* enclosing program: TACARA");
    }

    @Test
    void enrichesCopybookRecordWithCopybook() {
        CobolRetriever r = retriever(fullDao());
        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(copybookRecord(), 0.9)),
                params(8, 50000)).toString();
        assertThat(text).contains("* enclosing copybook: TACREC");
    }

    @Test
    void enrichesBmsMapWithMapset() {
        CobolRetriever r = retriever(fullDao());
        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(bmsMap(), 0.9)),
                params(8, 50000)).toString();
        assertThat(text).contains("* enclosing mapset: COTRTLI");
    }

    @Test
    void programHitIsNotEnriched() {
        CobolRetriever r = retriever(fullDao());
        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(programFrame(), 0.9)),
                params(8, 50000)).toString();
        assertThat(text).doesNotContain("* enclosing program:");
        assertThat(text).doesNotContain("* enclosing copybook:");
        assertThat(text).doesNotContain("* enclosing mapset:");
    }

    @Test
    void skipsEnrichment_whenParentIsItselfAHit() {
        CobolRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(paragraph(), 0.9),
                new ScoredChunk(programFrame(), 0.85));

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        SearchHit paraHit = hits.stream()
                .filter(h -> "TACARA.MAIN".equals(h.chunkId()))
                .findFirst().orElseThrow();
        assertThat(paraHit.snippet()).doesNotContain("* enclosing program:");
        assertThat(paraHit.snippet()).doesNotContain("PROGRAM-ID. TACARA.");
    }

    @Test
    void skipsEnrichment_whenParentNotInDao() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("TACARA.MAIN", paragraph()); // the member, but NOT its parent
        CobolRetriever r = retriever(dao);

        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(paragraph(), 0.9)),
                params(8, 50000)).toString();
        assertThat(text).doesNotContain("* enclosing program:");
        assertThat(text).contains("MAIN.");
    }

    @Test
    void parentEnrichmentCappedAt4000Chars() {
        String bigContent = "X".repeat(5000) + "\n";
        PxChunk bigParent = cobol("TACARA", "program", null, bigContent);
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("TACARA", bigParent);
        CobolRetriever r = retriever(dao);

        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(paragraph(), 0.9)),
                params(8, 50000)).toString();
        assertThat(text).contains("* enclosing program: TACARA");
        assertThat(text).contains("* …");
        // the 5000-char parent body is cut to exactly 4000 chars
        long xCount = text.chars().filter(ch -> ch == 'X').count();
        assertThat(xCount).isEqualTo(4000);
    }

    // ------------------------------------------------------------------
    // Self-contained (no dao)
    // ------------------------------------------------------------------

    @Test
    void selfContained_noDao_noEnrichment_noNpe() {
        CobolRetriever r = new CobolRetriever(); // no-arg: no dao
        List<ScoredChunk> chunks = List.of(new ScoredChunk(paragraph(), 0.9));

        String text = r.buildPromptForFindings("proj", chunks, params(8, 50000)).toString();
        assertThat(text).doesNotContain("* enclosing program:");
        assertThat(text).contains("MAIN.");

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits.get(0).snippet()).isEqualTo("MAIN.\n    CONTINUE.\n");
    }

    @Test
    void withoutDao_missingParts_fallBackToBestPart() {
        CobolRetriever r = new CobolRetriever(); // no dao
        PxChunk p0 = part("TACARA.MAIN", "paragraph", "TACARA", 0, 2, "MAIN.\n");

        // only part 0 in the input; part 1 missing and no dao -> best part, no exception
        List<ScoredChunk> chunks = List.of(new ScoredChunk(p0, 0.9));
        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).score()).isEqualTo(0.9);
        assertThat(hits.get(0).snippet()).contains("MAIN.");
        assertThat(hits.get(0).snippet()).doesNotContain("CONTINUE.");
    }

    // ------------------------------------------------------------------
    // POINTERS / budget / validators
    // ------------------------------------------------------------------

    @Test
    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    void pointersLevelRendersPointerBlock_notContent() {
        PxChunk chunk = PxChunk.create(c -> {
            c.setId("TACARA.MAIN");
            c.setFile("/proj/TACARA.cbl");
            c.setParent("TACARA");
            c.setMimeType("text/x-cobol-code");
            c.setPart(0);
            c.setTotal(1);
            c.setContent("MAIN.\n    MOVE 'X' TO WS.\n");
            c.getMetadata().put(CobolCodeSection.METADATA_KEY, "paragraph");
            c.getMetadata().put("graph_node", "TACARA.MAIN");
        });
        SearchParams pointers = params(8, 50000);
        pointers.setContentLevel(ContentLevel.POINTERS);

        String prompt = retriever(fullDao()).buildPromptForFindings(
                "proj", List.of(new ScoredChunk(chunk, 0.9)), pointers).toString();

        assertThat(prompt)
                .contains("## /proj/TACARA.cbl")
                .contains("chunk_id: \"TACARA.MAIN\"")
                .contains("score: 0.90")
                .contains("→ readFile(\"/proj/TACARA.cbl\")")
                .contains("→ readBySignature(\"TACARA.MAIN\")")
                .contains("→ graphNode(\"TACARA.MAIN\")")
                .doesNotContain("MOVE 'X' TO WS.")
                .doesNotContain("* enclosing program:");
    }

    @Test
    void respectsBudget() {
        CobolRetriever r = retriever(new InMemoryChunkDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(cobol("AAA", "program", null, "A\n"), 0.95),
                new ScoredChunk(cobol("BBB", "program", null, "B\n"), 0.9),
                new ScoredChunk(cobol("CCC", "program", null, "C\n"), 0.85),
                new ScoredChunk(cobol("DDD", "program", null, "D\n"), 0.8));

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(8, 100));
        assertThat(prompt.length()).isLessThanOrEqualTo(100);
        assertThat(countSections(prompt.toString())).isLessThan(4);
    }

    @Test
    void capsAtMaxResult() {
        CobolRetriever r = retriever(new InMemoryChunkDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(cobol("AAA", "program", null, "A\n"), 0.95),
                new ScoredChunk(cobol("BBB", "program", null, "B\n"), 0.9),
                new ScoredChunk(cobol("CCC", "program", null, "C\n"), 0.85),
                new ScoredChunk(cobol("DDD", "program", null, "D\n"), 0.8),
                new ScoredChunk(cobol("EEE", "program", null, "E\n"), 0.75));

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(2, 50000));
        assertThat(countSections(prompt.toString())).isEqualTo(2);
    }

    @Test
    void validatorRejects_promptEmpty() {
        CobolRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(paragraph(), 0.9));

        Function<String, Boolean> reject = text -> false;
        assertThat(r.buildPromptForFindings("proj", chunks, params(8, 50000), reject)).isEmpty();
    }

    @Test
    void validatorAccepts_promptKept() {
        CobolRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(paragraph(), 0.9));

        Function<String, Boolean> accept = text -> true;
        assertThat(r.buildPromptForFindings("proj", chunks, params(8, 50000), accept)).isNotEmpty();
    }

    @Test
    @SuppressWarnings("unchecked") // raw Function[] to pass a single null validator element
    void nullValidatorIgnored() {
        CobolRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(paragraph(), 0.9));

        Function<String, Boolean> nullValidator = null;
        assertThat(r.buildPromptForFindings("proj", chunks, params(8, 50000),
                new Function[]{nullValidator})).isNotEmpty();
    }
}
