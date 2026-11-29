package de.spraener.prjxp.gldrtrvr.code.java;

import de.spraener.prjxp.common.config.GraphRerankConfig;
import de.spraener.prjxp.common.config.PrjXPEmbeddingStoreReference;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.retrieval.SearchParams;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingService;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingStrategy;
import de.spraener.prjxp.gldrtrvr.chunks.LeidenWeightRankingStrategy;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 02 (Graphify-Tool-V2): the default dependency cap is 5. Verified via the retrieved
 * prompt: a class frame whose dependency chunk holds 8 entries renders at most 5 of them.
 * <p>
 * Plain unit test (no Spring context): the module ships no {@code @SpringBootConfiguration}
 * and the legacy {@code prjxp-enriched.jsonl} fixture does not exist, so the previous
 * {@code @SpringBootTest} setup could never start a context with active tests.
 */
class JavaRetrieverTest {

    private PxChunkDao inMemoryDao(PxChunk... chunks) {
        Map<String, List<PxChunk>> db = new HashMap<>();
        for (PxChunk c : chunks) {
            db.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(c);
        }
        PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
        ref.setDefault(true);
        return new PxChunkDao() {
            @Override
            public PrjXPEmbeddingStoreReference getStoreReference() {
                return ref;
            }

            @Override
            public List<PxChunk> findById(String id) {
                return db.getOrDefault(id, List.of());
            }

            @Override
            public List<PxChunk> findByMetaData(Map<String, String> metaData) {
                return List.of();
            }

            @Override
            public List<PxChunk> findRelevant(String question, int maxResults, double minScore) {
                return List.of();
            }

            @Override
            public Stream<PxChunk> findAll() {
                return db.values().stream().flatMap(List::stream);
            }
        };
    }

    private JavaRetriever retrieverWith(PxChunk... chunks) {
        PxChunkDaoProvider provider = new PxChunkDaoProvider(List.of(inMemoryDao(chunks)));
        List<ChunkRankingStrategy> strategies = List.of(new LeidenWeightRankingStrategy());
        ChunkRankingService rankingService = new ChunkRankingService(strategies, new GraphRerankConfig());
        return new JavaRetriever(provider, rankingService);
    }

    @Test
    void defaultMaxDependencyEntriesIsFive() {
        // leiden_weight > 0 so the chunk gets a non-zero root rank and is not skipped
        PxChunk clazz = PxChunk.create(
                c -> c.setId("de.test.PointerClass"),
                c -> c.setFile("/abs/de/test/PointerClass.java"),
                c -> c.setContent("class PointerClass {}"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put("java_code_section", "classFrame"),
                c -> c.getMetadata().put("leiden_weight", "1.0"));
        StringBuilder deps = new StringBuilder("## Dependencies of de.test.PointerClass:\n\n**Outgoing**\n");
        for (int i = 0; i < 8; i++) {
            deps.append("  * de.test.dep.D").append(i).append('\n');
        }
        PxChunk dep = PxChunk.create(
                c -> c.setId("de.test.PointerClass.dependencies"),
                c -> c.setContent(deps.toString()),
                c -> c.setPart(0),
                c -> c.setTotal(1));

        JavaRetriever retriever = retrieverWith(clazz, dep);
        String prompt = retriever.buildPromptForFindings(
                "default", List.of(new ScoredChunk(clazz, 1.0)), new SearchParams(20, 0.85)).toString();

        long entries = prompt.lines().filter(l -> l.startsWith("  * ")).count();
        assertThat(entries).as("dependency section rendered").isGreaterThan(0);
        assertThat(entries).as("at most the default cap of 5 entries").isLessThanOrEqualTo(5);
    }

    // ---- empty / non-Java findings ----

    @Test
    void buildPromptForFindingsWithoutJavaChunksReturnsEmptyPrompt() {
        PxChunk plain = PxChunk.create(
                c -> c.setId("readme.md"),
                c -> c.setContent("some text"),
                c -> c.setPart(0),
                c -> c.setTotal(1));
        JavaRetriever retriever = retrieverWith(plain);
        // a null finding must be filtered out, too (defensive branch of isJavaChunk)
        List<ScoredChunk> findings = new ArrayList<>(List.of(new ScoredChunk(plain, 1.0), new ScoredChunk(null, 1.0)));

        assertThat(retriever.buildPromptForFindings("default", findings, new SearchParams(20, 0.85)).toString()).isEmpty();
    }

    // ---- retrieveSearchHits ----

    @Test
    void retrieveSearchHitsWithEmptyFindingsReturnsEmptyList() {
        JavaRetriever retriever = retrieverWith();

        assertThat(retriever.retrieveSearchHits("default", List.of())).isEmpty();
    }

    @Test
    void retrieveSearchHitsReturnsHitsForJavaChunks() {
        PxChunk clazz = PxChunk.create(
                c -> c.setId("de.test.PointerClass"),
                c -> c.setFile("/abs/de/test/PointerClass.java"),
                c -> c.setContent("class PointerClass {}"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put("java_code_section", "classFrame"),
                c -> c.getMetadata().put("leiden_weight", "1.0"));
        JavaRetriever retriever = retrieverWith(clazz);

        var hits = retriever.retrieveSearchHits("default", List.of(new ScoredChunk(clazz, 0.9)));

        assertThat(hits).hasSize(1);
        assertThat(hits.get(0).chunkId()).isEqualTo("de.test.PointerClass");
        // the hit score is the tree root rank: leiden weight 1.0 * bGraph 5.0, scaled by the
        // similarity score 0.9
        assertThat(hits.get(0).score()).isEqualTo(4.5);
        assertThat(hits.get(0).file()).isEqualTo("/abs/de/test/PointerClass.java");
    }

    // ---- POINTERS layer: dependencyTarget branches ----

    @Test
    void pointersPromptForFilelessDependencyChunkPointsAtParentType() {
        PxChunk dep = PxChunk.create(
                c -> c.setId("de.test.TypeA.dependencies"),
                c -> c.setParent("de.test.TypeA"),
                c -> c.setContent("  * de.test.dep.D0"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put("java_code_section", "dependenciesInfo"));
        JavaRetriever retriever = retrieverWith(dep);
        SearchParams params = new SearchParams(20, 0.85);
        params.setContentLevel(ContentLevel.POINTERS);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(dep, 1.0)), params).toString();

        assertThat(prompt).contains("## de.test.TypeA");
        assertThat(prompt).contains("chunk_id: \"de.test.TypeA.dependencies\"");
        assertThat(prompt).contains("→ graphNode(\"de.test.TypeA\")");
    }

    @Test
    void pointersPromptForFilelessChunkWithoutParentFallsBackToId() {
        // null parent: dependencyTarget is null, the heading falls back to the chunk id
        PxChunk orphan = PxChunk.create(
                c -> c.setId("de.test.Orphan"),
                c -> c.setContent("orphan content"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put("java_code_section", "method"));
        // blank parent: dependencyTarget is null, too
        PxChunk blankParent = PxChunk.create(
                c -> c.setId("de.test.BlankParent"),
                c -> c.setParent("   "),
                c -> c.setContent("blank parent content"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put("java_code_section", "method"));
        JavaRetriever retriever = retrieverWith(orphan, blankParent);
        SearchParams params = new SearchParams(20, 0.85);
        params.setContentLevel(ContentLevel.POINTERS);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(orphan, 1.0), new ScoredChunk(blankParent, 1.0)), params).toString();

        assertThat(prompt).contains("## de.test.Orphan");
        assertThat(prompt).contains("## de.test.BlankParent");
        assertThat(prompt).doesNotContain("graphNode(");   // no parent, no graph node
    }

    // ---- combineScoredChunksByID: multi-part reassembly ----

    @Test
    void multipartChunkIsReassembledFromDao() {
        PxChunk part0 = PxChunk.create(
                c -> c.setId("de.test.Long"),
                c -> c.setFile("/abs/de/test/Long.java"),
                c -> c.setContent("PART-ONE-CONTENT"),
                c -> c.setPart(0),
                c -> c.setTotal(2),
                c -> c.getMetadata().put("java_code_section", "classFrame"),
                c -> c.getMetadata().put("leiden_weight", "1.0"));
        PxChunk part1 = PxChunk.create(
                c -> c.setId("de.test.Long"),
                c -> c.setContent("PART-TWO-CONTENT"),
                c -> c.setPart(1),
                c -> c.setTotal(2),
                c -> c.getMetadata().put("java_code_section", "classFrame"));
        JavaRetriever retriever = retrieverWith(part0, part1);

        String prompt = retriever.buildPromptForFindings(
                "default", List.of(new ScoredChunk(part0, 1.0)), new SearchParams(20, 0.85)).toString();

        assertThat(prompt).contains("PART-ONE-CONTENT").contains("PART-TWO-CONTENT");
    }

    @Test
    void multipartChunkMissingFromDaoIsSkippedWithWarning() {
        // total=2 but the DAO holds nothing for the id: the combine fails, the chunk is
        // dropped with a warning, and the prompt stays empty
        PxChunk part0 = PxChunk.create(
                c -> c.setId("de.test.Ghost"),
                c -> c.setContent("GHOST"),
                c -> c.setPart(0),
                c -> c.setTotal(2),
                c -> c.getMetadata().put("java_code_section", "classFrame"),
                c -> c.getMetadata().put("leiden_weight", "1.0"));
        JavaRetriever retriever = retrieverWith();

        String prompt = retriever.buildPromptForFindings(
                "default", List.of(new ScoredChunk(part0, 1.0)), new SearchParams(20, 0.85)).toString();

        assertThat(prompt).isEmpty();
    }
}
