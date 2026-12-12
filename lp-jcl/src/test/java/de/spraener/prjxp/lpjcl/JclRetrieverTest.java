package de.spraener.prjxp.lpjcl;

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

class JclRetrieverTest {

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private static PxChunk jcl(String id, String section, String parent, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType("text/x-jcl-code");
            c.setPart(0);
            c.setTotal(1);
            c.setContent(content);
            if (section != null) {
                c.getMetadata().put(JclCodeSection.METADATA_KEY, section);
            }
        });
    }

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private static PxChunk part(String id, String section, String parent, int part, int total, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType("text/x-jcl-code");
            c.setPart(part);
            c.setTotal(total);
            c.setOverlap(0);
            c.setContent(content);
            c.getMetadata().put(JclCodeSection.METADATA_KEY, section);
        });
    }

    private static PxChunk jobFrame() {
        return jcl("BNKSTMTC", "job", null, "//BNKSTMTC JOB (001),RUN\n");
    }

    private static PxChunk step() {
        return jcl("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", "//BNKCSTMT EXEC PGM=IKJEFT01\n");
    }

    private static InMemoryChunkDao fullDao() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("BNKSTMTC", jobFrame());
        dao.put("BNKSTMTC.BNKCSTMT", step());
        return dao;
    }

    private static JclRetriever retriever(InMemoryChunkDao dao) {
        return new JclRetriever(new TestChunkDaoProvider(dao));
    }

    private static SearchParams params(int maxResult, int maxContentLength, ContentLevel level) {
        SearchParams p = new SearchParams(maxResult, 0.0);
        p.setMaxContentLength(maxContentLength);
        if (level != null) {
            p.setContentLevel(level);
        }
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
    void filtersNonJclChunks() {
        PxChunk javaChunk = PxChunk.create(c -> {
            c.setId("com/example/Foo");
            c.setMimeType("text/x-java");
            c.setContent("class Foo {}\n");
        });
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(jobFrame(), 0.9),
                new ScoredChunk(javaChunk, 0.95));
        JclRetriever r = retriever(fullDao());

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(8, 50000, null));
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
                new ScoredChunk(jobFrame(), 0.9));
        JclRetriever r = retriever(fullDao());

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("BNKSTMTC");
    }

    @Test
    void groupsById_bestScore() {
        PxChunk high = jcl("BNKSTMTC", "job", null, "JOB\nHIGH\n");
        PxChunk low = jcl("BNKSTMTC", "job", null, "JOB\nLOW\n");
        List<ScoredChunk> chunks = List.of(new ScoredChunk(low, 0.7), new ScoredChunk(high, 0.9));
        JclRetriever r = retriever(fullDao());

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(8, 50000, null));
        assertThat(countSections(prompt.toString())).isEqualTo(1);
        assertThat(prompt.toString()).contains("HIGH").doesNotContain("LOW");

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).score()).isEqualTo(0.9);
        assertThat(hits.get(0).snippet()).contains("HIGH").doesNotContain("LOW");
    }

    @Test
    void combinesPartsFromHitSet() {
        PxChunk p0 = part("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", 0, 2, "//BNKCSTMT EXEC\n");
        PxChunk p1 = part("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", 1, 2, "//SYSPRINT DD\n");
        JclRetriever r = retriever(new InMemoryChunkDao()); // empty dao: no enrichment

        List<ScoredChunk> chunks = List.of(new ScoredChunk(p0, 0.9), new ScoredChunk(p1, 0.8));
        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("BNKSTMTC.BNKCSTMT");
        assertThat(hits.get(0).snippet()).contains("EXEC");
        assertThat(hits.get(0).snippet()).contains("SYSPRINT");
    }

    @Test
    void combinesPartsViaDao_whenMissing() {
        PxChunk p0 = part("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", 0, 2, "//BNKCSTMT EXEC\n");
        PxChunk p1 = part("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", 1, 2, "//SYSPRINT DD\n");
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("BNKSTMTC.BNKCSTMT", p0, p1);
        JclRetriever r = retriever(dao);

        List<ScoredChunk> chunks = List.of(new ScoredChunk(p0, 0.9));
        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).snippet()).contains("EXEC");
        assertThat(hits.get(0).snippet()).contains("SYSPRINT");
    }

    @Test
    void sortedByScoreDescThenIdAsc() {
        JclRetriever r = retriever(new InMemoryChunkDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(jcl("AAA", "job", null, "A\n"), 0.5),
                new ScoredChunk(jcl("BBB", "job", null, "B\n"), 0.9),
                new ScoredChunk(jcl("CCC", "job", null, "C\n"), 0.7));

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).extracting(SearchHit::chunkId)
                .containsExactly("BBB", "CCC", "AAA");

        List<SearchHit> tied = r.retrieveSearchHits("proj", List.of(
                new ScoredChunk(jcl("BBB", "job", null, "B\n"), 0.5),
                new ScoredChunk(jcl("AAA", "job", null, "A\n"), 0.5)));
        assertThat(tied).extracting(SearchHit::chunkId).containsExactly("AAA", "BBB");
    }

    // ------------------------------------------------------------------
    // Enrichment
    // ------------------------------------------------------------------

    @Test
    void enrichesStepWithJobFrame() {
        JclRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(step(), 0.9));

        String text = r.buildPromptForFindings("proj", chunks, params(8, 50000, null)).toString();
        int marker = text.indexOf("* enclosing job: BNKSTMTC");
        int frame = text.indexOf("//BNKSTMTC JOB");
        int stepLine = text.indexOf("BNKCSTMT EXEC");
        assertThat(marker).as("parent marker").isGreaterThanOrEqualTo(0);
        assertThat(marker).isLessThan(frame);
        assertThat(frame).isLessThan(stepLine);

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).source()).isEqualTo("jcl");
        assertThat(hits.get(0).snippet()).contains("* enclosing job: BNKSTMTC");
    }

    @Test
    void jobHitIsNotEnriched() {
        JclRetriever r = retriever(fullDao());
        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(jobFrame(), 0.9)),
                params(8, 50000, null)).toString();
        assertThat(text).doesNotContain("* enclosing job:");
    }

    @Test
    void skipsEnrichment_whenParentIsItselfAHit() {
        JclRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(step(), 0.9),
                new ScoredChunk(jobFrame(), 0.85));

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        SearchHit stepHit = hits.stream()
                .filter(h -> "BNKSTMTC.BNKCSTMT".equals(h.chunkId()))
                .findFirst().orElseThrow();
        assertThat(stepHit.snippet()).doesNotContain("* enclosing job:");
    }

    @Test
    void skipsEnrichment_whenParentNotInDao() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("BNKSTMTC.BNKCSTMT", step()); // the member, but NOT its parent
        JclRetriever r = retriever(dao);

        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(step(), 0.9)),
                params(8, 50000, null)).toString();
        assertThat(text).doesNotContain("* enclosing job:");
        assertThat(text).contains("BNKCSTMT EXEC");
    }

    @Test
    void parentEnrichmentCappedAt4000Chars() {
        String bigContent = "X".repeat(5000) + "\n";
        PxChunk bigParent = jcl("BNKSTMTC", "job", null, bigContent);
        InMemoryChunkDao dao = new InMemoryChunkDao();
        dao.put("BNKSTMTC", bigParent);
        JclRetriever r = retriever(dao);

        // the step content must not contain 'X' so the count measures the capped parent only
        PxChunk stepNoX = jcl("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", "//BNKCSTMT RUN PGM=IKJEFT01\n");
        String text = r.buildPromptForFindings("proj", List.of(new ScoredChunk(stepNoX, 0.9)),
                params(8, 50000, null)).toString();
        assertThat(text).contains("* enclosing job: BNKSTMTC");
        assertThat(text).contains("* …");
        long xCount = text.chars().filter(ch -> ch == 'X').count();
        assertThat(xCount).isEqualTo(4000);
    }

    // ------------------------------------------------------------------
    // Self-contained (no dao)
    // ------------------------------------------------------------------

    @Test
    void selfContained_noDao_noEnrichment_noNpe() {
        JclRetriever r = new JclRetriever(); // no-arg: no dao
        List<ScoredChunk> chunks = List.of(new ScoredChunk(step(), 0.9));

        String text = r.buildPromptForFindings("proj", chunks, params(8, 50000, null)).toString();
        assertThat(text).doesNotContain("* enclosing job:");
        assertThat(text).contains("BNKCSTMT EXEC");

        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits.get(0).snippet()).isEqualTo("//BNKCSTMT EXEC PGM=IKJEFT01\n");
    }

    @Test
    void withoutDao_missingParts_fallBackToBestPart() {
        JclRetriever r = new JclRetriever(); // no dao
        PxChunk p0 = part("BNKSTMTC.BNKCSTMT", "step", "BNKSTMTC", 0, 2, "//BNKCSTMT EXEC\n");

        List<ScoredChunk> chunks = List.of(new ScoredChunk(p0, 0.9));
        List<SearchHit> hits = r.retrieveSearchHits("proj", chunks);
        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).score()).isEqualTo(0.9);
        assertThat(hits.get(0).snippet()).contains("EXEC");
        assertThat(hits.get(0).snippet()).doesNotContain("SYSPRINT");
    }

    // ------------------------------------------------------------------
    // POINTERS / budget / validators
    // ------------------------------------------------------------------

    @Test
    void pointersLevelRendersPointerBlock_notContent() {
        PxChunk chunk = PxChunk.create(c -> {
            c.setId("BNKSTMTC.BNKCSTMT");
            c.setFile("/proj/CardDemo.jcl");
            c.setParent("BNKSTMTC");
            c.setMimeType("text/x-jcl-code");
            c.setPart(0);
            c.setTotal(1);
            c.setContent("//BNKCSTMT EXEC PGM=IKJEFT01\n");
            c.getMetadata().put(JclCodeSection.METADATA_KEY, "step");
            c.getMetadata().put("graph_node", "BNKSTMTC.BNKCSTMT");
        });
        SearchParams pointers = params(8, 50000, ContentLevel.POINTERS);

        String prompt = retriever(fullDao()).buildPromptForFindings(
                "proj", List.of(new ScoredChunk(chunk, 0.9)), pointers).toString();

        assertThat(prompt)
                .contains("## /proj/CardDemo.jcl")
                .contains("chunk_id: \"BNKSTMTC.BNKCSTMT\"")
                .contains("score: 0.90")
                .doesNotContain("PGM=IKJEFT01")
                .doesNotContain("* enclosing job:");
    }

    @Test
    void respectsBudget() {
        JclRetriever r = retriever(new InMemoryChunkDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(jcl("AAA", "job", null, "A\n"), 0.95),
                new ScoredChunk(jcl("BBB", "job", null, "B\n"), 0.9),
                new ScoredChunk(jcl("CCC", "job", null, "C\n"), 0.85),
                new ScoredChunk(jcl("DDD", "job", null, "D\n"), 0.8));

        // a budget of 30 fits exactly one 18-char block, so the rest must be dropped
        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(8, 30, null));
        assertThat(prompt.length()).isLessThanOrEqualTo(30);
        assertThat(countSections(prompt.toString())).isEqualTo(1);
    }

    @Test
    void capsAtMaxResult() {
        JclRetriever r = retriever(new InMemoryChunkDao());
        List<ScoredChunk> chunks = List.of(
                new ScoredChunk(jcl("AAA", "job", null, "A\n"), 0.95),
                new ScoredChunk(jcl("BBB", "job", null, "B\n"), 0.9),
                new ScoredChunk(jcl("CCC", "job", null, "C\n"), 0.85),
                new ScoredChunk(jcl("DDD", "job", null, "D\n"), 0.8),
                new ScoredChunk(jcl("EEE", "job", null, "E\n"), 0.75));

        StringBuilder prompt = r.buildPromptForFindings("proj", chunks, params(2, 50000, null));
        assertThat(countSections(prompt.toString())).isEqualTo(2);
    }

    @Test
    void validatorRejects_promptEmpty() {
        JclRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(step(), 0.9));

        Function<String, Boolean> reject = text -> false;
        assertThat(r.buildPromptForFindings("proj", chunks, params(8, 50000, null), reject)).isEmpty();
    }

    @Test
    void validatorAccepts_promptKept() {
        JclRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(step(), 0.9));

        Function<String, Boolean> accept = text -> true;
        assertThat(r.buildPromptForFindings("proj", chunks, params(8, 50000, null), accept)).isNotEmpty();
    }

    @Test
    @SuppressWarnings("unchecked") // raw Function[] to pass a single null validator element
    void nullValidatorIgnored() {
        JclRetriever r = retriever(fullDao());
        List<ScoredChunk> chunks = List.of(new ScoredChunk(step(), 0.9));

        Function<String, Boolean> nullValidator = null;
        assertThat(r.buildPromptForFindings("proj", chunks, params(8, 50000, null),
                new Function[]{nullValidator})).isNotEmpty();
    }

    @Test
    void hitMetadataCarriesSection() {
        JclRetriever r = new JclRetriever();
        List<SearchHit> hits = r.retrieveSearchHits("proj", List.of(new ScoredChunk(jobFrame(), 0.9)));
        assertThat(hits.get(0).metadata()).containsKey(JclCodeSection.METADATA_KEY);
    }
}
