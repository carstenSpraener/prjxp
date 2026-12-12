package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.retrieval.SearchParams;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PliRetrieverTest {

    private static PxChunk chunk(String id, String section, String parent, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType(PliCodeChunker.PLI_CODE_MIME_TYPE);
            c.setFile("/x/Main.pli");
            c.setContent(content);
            c.setPart(0);
            c.setTotal(1);
            c.setFromLine("1");
            c.setToLine("1");
            c.getMetadata().put(PliCodeSection.METADATA_KEY, section);
        });
    }

    private static PxChunkDaoProvider provider(PxChunkDao dao) {
        return new TestChunkDaoProvider(dao);
    }

    @Test
    void filtersToPliSections() {
        PxChunk pli = chunk("MAIN", "procedure", null, "MAIN body");
        PxChunk other = PxChunk.create(c -> {
            c.setId("OTHER");
            c.setContent("other body");
            c.setPart(0);
            c.setTotal(1);
            c.getMetadata().put("cobol_code_section", "program");
        });

        PliRetriever uut = new PliRetriever();
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(pli, 0.5), new ScoredChunk(other, 0.9)));

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("MAIN");
    }

    @Test
    void sortsByScoreDescThenId() {
        PxChunk a = chunk("A", "procedure", null, "a");
        PxChunk b = chunk("B", "procedure", null, "b");
        PxChunk c = chunk("C", "procedure", null, "c");

        PliRetriever uut = new PliRetriever();
        // same score for A and B → id breaks the tie (A before B); C has the highest score
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(b, 0.5), new ScoredChunk(a, 0.5), new ScoredChunk(c, 0.9)));

        assertThat(hits).extracting(SearchHit::chunkId).containsExactly("C", "A", "B");
    }

    @Test
    void bestScoreWinsWithinId() {
        PxChunk a1 = chunk("A", "procedure", null, "a-low");
        PxChunk a2 = chunk("A", "procedure", null, "a-high");

        PliRetriever uut = new PliRetriever();
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(a1, 0.2), new ScoredChunk(a2, 0.8)));

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("A");
        assertThat(hits.get(0).snippet()).contains("a-high");
    }

    @Test
    void pointersLevel_rendersPointers() {
        PxChunk a = chunk("MAIN", "procedure", null, "MAIN body");
        SearchParams params = new SearchParams(10, 0.0);
        params.setMaxContentLength(10000);
        params.setContentLevel(ContentLevel.POINTERS);

        PliRetriever uut = new PliRetriever();
        StringBuilder prompt = uut.buildPromptForFindings("p",
                List.of(new ScoredChunk(a, 0.5)), params);

        assertThat(prompt.toString()).contains("MAIN");
    }

    @Test
    void labelHit_enrichedWithEnclosingProcedure() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        PxChunk parent = chunk("MAIN", "procedure", null, "MAIN frame content");
        dao.put("MAIN", parent);
        PxChunk label = chunk("MAIN.READ_LOOP", "label", "MAIN", "READ_LOOP body");

        PliRetriever uut = new PliRetriever(provider(dao));
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(label, 0.5)));

        assertThat(hits).hasSize(1);
        String content = hits.get(0).snippet();
        assertThat(content).contains("* enclosing procedure: MAIN");
        assertThat(content).contains("MAIN frame content");
        assertThat(content).contains("READ_LOOP body");
    }

    @Test
    void nestedProcedureHit_enrichedWithEnclosingProcedure() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        PxChunk parent = chunk("MAIN", "procedure", null, "MAIN frame content");
        dao.put("MAIN", parent);
        PxChunk nested = chunk("MAIN.NESTED", "procedure", "MAIN", "NESTED body");

        PliRetriever uut = new PliRetriever(provider(dao));
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(nested, 0.5)));

        assertThat(hits.get(0).snippet()).contains("* enclosing procedure: MAIN");
    }

    @Test
    void topLevelAndHeader_notEnriched() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        PxChunk topLevel = chunk("MAIN", "procedure", null, "MAIN body");
        PxChunk header = chunk("MAIN.PROLOGUE", "header", null, "prologue");

        PliRetriever uut = new PliRetriever(provider(dao));
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(topLevel, 0.5), new ScoredChunk(header, 0.4)));

        assertThat(hits.get(0).snippet()).doesNotContain("enclosing procedure");
        assertThat(hits.get(1).snippet()).doesNotContain("enclosing procedure");
    }

    @Test
    void parentInHitSet_notPrepended() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        PxChunk parent = chunk("MAIN", "procedure", null, "MAIN frame content");
        dao.put("MAIN", parent);
        PxChunk label = chunk("MAIN.READ_LOOP", "label", "MAIN", "READ_LOOP body");

        PliRetriever uut = new PliRetriever(provider(dao));
        // both the parent and the label are hits → the parent is rendered as its own section,
        // not prepended above the label
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(label, 0.9), new ScoredChunk(parent, 0.5)));

        SearchHit labelHit = hits.stream()
                .filter(h -> h.chunkId().equals("MAIN.READ_LOOP")).findFirst().orElseThrow();
        assertThat(labelHit.snippet()).doesNotContain("enclosing procedure");
    }

    @Test
    void parentContentCappedAt4000() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        String big = "x".repeat(5000);
        PxChunk parent = chunk("MAIN", "procedure", null, big);
        dao.put("MAIN", parent);
        PxChunk label = chunk("MAIN.READ_LOOP", "label", "MAIN", "body");

        SearchParams params = new SearchParams(10, 0.0);
        params.setMaxContentLength(100000);

        PliRetriever uut = new PliRetriever(provider(dao));
        String text = uut.buildPromptForFindings("p",
                List.of(new ScoredChunk(label, 0.5)), params).toString();

        assertThat(text).contains("* …");
        // the parent content is capped at 4000 chars, so not all 5000 x's appear
        long xCount = text.chars().filter(c -> c == 'x').count();
        assertThat(xCount).isGreaterThanOrEqualTo(4000);
        assertThat(xCount).isLessThan(5000);
    }

    @Test
    void noDao_noEnrichment() {
        PxChunk label = chunk("MAIN.READ_LOOP", "label", "MAIN", "READ_LOOP body");
        PliRetriever uut = new PliRetriever(); // no dao
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(label, 0.5)));
        assertThat(hits.get(0).snippet()).doesNotContain("enclosing procedure");
    }

    @Test
    void multiPartCombinedViaDao() {
        InMemoryChunkDao dao = new InMemoryChunkDao();
        PxChunk p0 = chunk("MAIN", "procedure", null, "part0-");
        p0.setPart(0);
        p0.setTotal(2);
        PxChunk p1 = chunk("MAIN", "procedure", null, "part1");
        p1.setPart(1);
        p1.setTotal(2);
        dao.put("MAIN", p0, p1);

        // only part 0 is in the hit set; the retriever fetches part 1 via the dao
        PliRetriever uut = new PliRetriever(provider(dao));
        List<SearchHit> hits = uut.retrieveSearchHits("p",
                List.of(new ScoredChunk(p0, 0.5)));

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).snippet()).contains("part0-");
        assertThat(hits.get(0).snippet()).contains("part1");
    }
}
