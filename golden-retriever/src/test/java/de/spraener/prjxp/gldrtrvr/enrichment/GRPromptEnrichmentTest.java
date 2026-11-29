package de.spraener.prjxp.gldrtrvr.enrichment;

import de.spraener.prjxp.common.config.GraphRerankConfig;
import de.spraener.prjxp.common.config.PrjXPEmbeddingStoreReference;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.retrieval.SearchParams;
import de.spraener.prjxp.gldrtrvr.RetrieverRegistry;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingService;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingStrategy;
import de.spraener.prjxp.gldrtrvr.md.MarkdownRetriever;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.data.Offset.offset;

class GRPromptEnrichmentTest {

    private final GRPromptEnrichment enrichment = new GRPromptEnrichment(null, new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of()));

    @Test
    void reIterateSnapsOffGridThresholdToNextLowerGridPoint() {
        SearchParams params = new SearchParams(20, 0.93);

        enrichment.reIterate(params);

        assertThat(params.getMinScore()).isCloseTo(0.90, offset(1e-9));
        assertThat(params.getEffectiveMinScore()).isCloseTo(0.90, offset(1e-9));
        assertThat(params.getFallbackRounds()).isEqualTo(1);
    }

    @Test
    void reIterateOnGridThresholdMovesToNextLowerPoint() {
        SearchParams params = new SearchParams(20, 0.85);

        enrichment.reIterate(params);

        assertThat(params.getMinScore()).isCloseTo(0.80, offset(1e-9));
    }

    @Test
    void reIterateSequenceFollowsCanonicalGrid() {
        SearchParams params = new SearchParams(20, 0.97);

        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.95, offset(1e-9));
        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.90, offset(1e-9));
        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.85, offset(1e-9));
        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.80, offset(1e-9));
        assertThat(params.getFallbackRounds()).isEqualTo(4);
    }

    @Test
    void reIterateAbortsBelowHalf() {
        SearchParams params = new SearchParams(20, 0.50);

        enrichment.reIterate(params);

        assertThat(params.getMinScore()).isCloseTo(0.45, offset(1e-9));
        assertThat(params.isAbort()).isTrue();
    }

    @Test
    void reIterateStillGrowsMaxResultBelow16() {
        SearchParams params = new SearchParams(8, 0.93);

        enrichment.reIterate(params);

        assertThat(params.getMaxResult()).isEqualTo(10);
        assertThat(params.getMinScore()).isCloseTo(0.93, offset(1e-9));
        assertThat(params.getFallbackRounds()).isEqualTo(0);
    }

    @Test
    void totalBudgetSkipsRetrieversThatDoNotFit() {
        var withBudget = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(new FakeChunkDao("test"))),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(
                        new FixedRetriever("A".repeat(40_000)),
                        new FixedRetriever("B".repeat(40_000)))));

        String result = withBudget.enrich("test", "query", List.of(),
                c -> "CTX[" + c + "]",
                s -> s.length() > 0);

        assertThat(result).contains("AAAA");
        assertThat(result).doesNotContain("BBBB");
        assertThat(result).contains("Groessenlimit");
    }

    @Test
    void totalBudgetKeepsRetrieversThatFit() {
        var withBudget = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(new FakeChunkDao("test"))),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(
                        new FixedRetriever("A".repeat(10_000)),
                        new FixedRetriever("B".repeat(10_000)))));

        String result = withBudget.enrich("test", "query", List.of(),
                c -> "CTX[" + c + "]",
                s -> s.length() > 0);

        assertThat(result).contains("AAAA");
        assertThat(result).contains("BBBB");
        assertThat(result).doesNotContain("Groessenlimit");
    }

    @Test
    void vectorScoresAreNotRerankedByLeidenWeight() {
        PxChunk central = PxChunk.create(c -> {
            c.setId("central");
            c.setContent("central");
            c.getMetadata().put("leiden_weight", "1.0");
        });
        PxChunk peripheral = PxChunk.create(c -> {
            c.setId("peripheral");
            c.setContent("peripheral");
            c.getMetadata().put("leiden_weight", "0.0");
        });
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(new ScoredChunk(central, 0.9), new ScoredChunk(peripheral, 0.9)));

        CapturingRetriever retriever = new CapturingRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        withDao.enrich("test", "query", List.of(),
                c -> c,
                s -> s.length() > 0);

        // The retriever path must receive the raw vector scores: the Leiden weight acts
        // additively inside ChunkRankingService (via ChunkNode), never multiplicatively here.
        assertThat(retriever.captured()).extracting(ScoredChunk::score)
                .containsExactly(0.9, 0.9);
    }

    // ---- Phase 02: test-class filter ----

    private static PxChunk chunk(String id, String file, String content) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setFile(file);
            c.setContent(content);
        });
    }

    private static List<ScoredChunk> mixedHits() {
        return List.of(
                new ScoredChunk(chunk("main-a", "src/main/java/A.java", "MAIN-A-CONTENT"), 0.9),
                new ScoredChunk(chunk("main-b", "src/main/java/B.java", "MAIN-B-CONTENT"), 0.9),
                new ScoredChunk(chunk("test-a", "src/test/java/ATest.java", "TEST-A-CONTENT"), 0.9),
                new ScoredChunk(chunk("test-b", "src/test/java/BTest.java", "TEST-B-CONTENT"), 0.9));
    }

    @Test
    void includeTestsFalseFiltersTestChunksFromPrompt() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", List.of(),
                new SearchParams(20, 0.85),
                sp -> sp,
                c -> c,
                false,
                s -> s.length() > 0);

        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getFile())
                .containsExactly("src/main/java/A.java", "src/main/java/B.java");
        assertThat(result)
                .contains("MAIN-A-CONTENT").contains("MAIN-B-CONTENT")
                .doesNotContain("TEST-A-CONTENT").doesNotContain("TEST-B-CONTENT");
    }

    @Test
    void includeTestsTrueKeepsAllChunks() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", List.of(),
                new SearchParams(20, 0.85),
                sp -> sp,
                c -> c,
                true,
                s -> s.length() > 0);

        assertThat(retriever.captured()).hasSize(4);
        assertThat(result)
                .contains("MAIN-A-CONTENT").contains("MAIN-B-CONTENT")
                .contains("TEST-A-CONTENT").contains("TEST-B-CONTENT");
    }

    @Test
    void legacyOverloadsDefaultToIncludeTestsTrue() {
        // Status quo for docpipe/ChatService: the old overloads keep test chunks
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        withDao.enrich("test", "query", 0.85, 20, false);

        assertThat(retriever.captured()).hasSize(4);
    }

    @Test
    void threeArgOverloadFiltersTestChunks() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", false);

        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getFile())
                .containsExactly("src/main/java/A.java", "src/main/java/B.java");
        assertThat(result).contains("Relevante Information aus dem Projekt 'test'")
                .doesNotContain("TEST-A-CONTENT");
    }

    @Test
    void twoArgOverloadKeepsTestChunks() {
        // Status quo: the plain overload keeps test chunks (includeTests=true)
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query");

        assertThat(retriever.captured()).hasSize(4);
        assertThat(result).contains("TEST-A-CONTENT");
    }

    @Test
    void sixArgMainOverloadDelegatesWithIncludeTestsTrue() {
        // The old main overload (docpipe/ChatService) keeps test chunks and maps prefetched chunks
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        PxChunk prefetched = chunk("pref", "src/main/java/Pref.java", "PREF-CONTENT");

        String result = withDao.enrich("test", "query", List.of(prefetched),
                new SearchParams(20, 0.85),
                sp -> sp,
                c -> c,
                s -> s.length() > 0);

        assertThat(retriever.captured()).hasSize(5);
        assertThat(result).contains("PREF-CONTENT").contains("TEST-A-CONTENT");
    }

    // ---- Phase 01 (Graphify-Tool-V2): the ContentLevel overload ----

    @Test
    void contentLevelOverloadWithFullBehavesLikeSkeletonsOnlyFalse() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ParamsCapturingRetriever retriever = new ParamsCapturingRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        withDao.enrich("test", "query", 0.85, 20, ContentLevel.FULL, false);

        assertThat(retriever.capturedParams().isSkeletonsOnly()).isFalse();
        assertThat(retriever.capturedParams().effectiveContentLevel()).isEqualTo(ContentLevel.FULL);
    }

    @Test
    void contentLevelOverloadWithSkeletonBehavesLikeSkeletonsOnlyTrue() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ParamsCapturingRetriever retriever = new ParamsCapturingRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        withDao.enrich("test", "query", 0.85, 20, ContentLevel.SKELETON, false);

        assertThat(retriever.capturedParams().effectiveContentLevel()).isEqualTo(ContentLevel.SKELETON);
    }

    // ---- Efficiency measure 1: NAMES renders filenames only, bypassing the retrievers ----

    @Test
    void namesLevelRendersFilenamesOnlyNotContent() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("a", "a/A.java", "A-CONTENT"), 0.99),
                new ScoredChunk(chunk("b", "b/B.java", "B-CONTENT"), 0.95)));

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", 0.85, 10, ContentLevel.NAMES, false);

        assertThat(result).contains("a/A.java").contains("b/B.java");
        assertThat(result).doesNotContain("A-CONTENT").doesNotContain("B-CONTENT");
        // the per-retriever loop is bypassed in NAMES mode
        assertThat(retriever.captured()).isEmpty();
    }

    // ---- Efficiency measure 5: AGGREGATED behaves like NAMES in the enrichment ----

    @Test
    void aggregatedLevelRendersFilenamesOnlyLikeNames() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("a", "a/A.java", "A-CONTENT"), 0.99),
                new ScoredChunk(chunk("b", "b/B.java", "B-CONTENT"), 0.95)));

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", 0.85, 10, ContentLevel.AGGREGATED, false);

        assertThat(result).contains("a/A.java").contains("b/B.java");
        assertThat(result).doesNotContain("A-CONTENT").doesNotContain("B-CONTENT");
        // the per-retriever loop is bypassed in AGGREGATED mode, too
        assertThat(retriever.captured()).isEmpty();
    }

    // ---- Phase 05: maxResults caps the number of distinct files ----

    private static List<ScoredChunk> threeFileHits() {
        return List.of(
                new ScoredChunk(chunk("a", "a/A.java", "A-CONTENT"), 0.99),
                new ScoredChunk(chunk("b", "b/B.java", "B-CONTENT"), 0.95),
                new ScoredChunk(chunk("c", "c/C.java", "C-CONTENT"), 0.90));
    }

    @Test
    void maxResultsOneCapsToBestFile() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(threeFileHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        withDao.enrich("test", "query", 0.85, 1, ContentLevel.FULL, false);

        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getFile())
                .containsExactly("a/A.java");
    }

    @Test
    void maxResultsThreeKeepsAllThreeFiles() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(threeFileHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        withDao.enrich("test", "query", 0.85, 3, ContentLevel.FULL, false);

        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getFile())
                .containsExactly("a/A.java", "b/B.java", "c/C.java");
    }

    // ---- Efficiency measure 4: per-file chunk cap (vectorSearch dedup) ----

    /** Five chunks of one long document (descending score) plus one chunk of a second file. */
    private static List<ScoredChunk> fivePlusOneHits() {
        return List.of(
                new ScoredChunk(chunk("doc-1", "docs/long.md", "DOC-1"), 0.99),
                new ScoredChunk(chunk("doc-2", "docs/long.md", "DOC-2"), 0.98),
                new ScoredChunk(chunk("doc-3", "docs/long.md", "DOC-3"), 0.97),
                new ScoredChunk(chunk("doc-4", "docs/long.md", "DOC-4"), 0.96),
                new ScoredChunk(chunk("doc-5", "docs/long.md", "DOC-5"), 0.95),
                new ScoredChunk(chunk("other-1", "src/A.java", "OTHER-1"), 0.94));
    }

    @Test
    void perFileCapKeepsOnlyTopNChunksOfADominantFile() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(fivePlusOneHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(10, 0.85);
        params.setMaxChunksPerFile(3);
        withDao.enrich("test", "query", List.of(), params, sp -> sp, c -> c, false, s -> s.length() > 0);

        // The long document contributes at most 3 (its top-scoring) chunks, not all 5.
        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getId())
                .containsExactly("doc-1", "doc-2", "doc-3", "other-1");
        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getContent())
                .contains("DOC-1", "DOC-2", "DOC-3", "OTHER-1")
                .doesNotContain("DOC-4", "DOC-5");
    }

    @Test
    void perFileCapAppliesEvenWhenFileCountIsBelowMaxFiles() {
        // Only one distinct file here (well below maxResults=10), yet the per-file cap must
        // still trim the redundant chunks of that single long document.
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(fivePlusOneHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(10, 0.85);
        params.setMaxChunksPerFile(2);
        withDao.enrich("test", "query", List.of(), params, sp -> sp, c -> c, false, s -> s.length() > 0);

        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getId())
                .containsExactly("doc-1", "doc-2", "other-1");
    }

    @Test
    void perFileCapDisabledWithNonPositiveValue() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(fivePlusOneHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(10, 0.85);
        params.setMaxChunksPerFile(0);   // disabled
        withDao.enrich("test", "query", List.of(), params, sp -> sp, c -> c, false, s -> s.length() > 0);

        assertThat(retriever.captured()).hasSize(6);
    }

    // ---- Phase 03b: size budget via doc-chunk windowing (vectorSearch path) ----

    @Test
    void largeMarkdownChunkKeepsEnrichedPromptWithinBudget() {
        String content = "lorem ipsum dolor\n".repeat(1200);   // ~22 KB
        PxChunk md = PxChunk.create(c -> {
            c.setId("big.md");
            c.setMimeType("text/markdown");
            c.setFile("docs/big.md");
            c.setContent(content);
            c.setPart(0);
            c.setTotal(1);
            c.getMetadata().put(PxChunk.PXCHUNK_TYPE, "PARAGRAPH");
        });

        PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
        ref.setProjectName("test");
        ref.setDefault(true);
        PxChunkDao dao = new PxChunkDao() {
            @Override
            public PrjXPEmbeddingStoreReference getStoreReference() {
                return ref;
            }

            @Override
            public List<PxChunk> findById(String id) {
                // Return a mutable copy: PxChunk.combine sorts the list in place (like the Lucene DAO).
                return "big.md".equals(id) ? new java.util.ArrayList<>(List.of(md)) : new java.util.ArrayList<>();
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
                return Stream.empty();
            }

            @Override
            public List<ScoredChunk> searchVector(String query, Map<String, String> filters, int limit) {
                return List.of(new ScoredChunk(md, 0.9));
            }
        };

        MarkdownRetriever mdRetriever = new MarkdownRetriever(
                new PxChunkDaoProvider(List.of(dao)),
                new ChunkRankingService(List.of(new ChunkRankingStrategy() {
                    @Override
                    public boolean supports(PxChunk chunk) {
                        return true;
                    }

                    @Override
                    public double rank(PxChunk chunk) {
                        return 1.0;
                    }
                }), new GraphRerankConfig()));

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(mdRetriever)));

        String result = withDao.enrich("test", "query", List.of(),
                c -> c,
                s -> s.length() > 0);

        assertThat(result).contains("readFile(\"docs/big.md\")");
        assertThat(result.length())
                .as("the 22 KB chunk must be windowed down to ~5 KB, not dumped in full")
                .isLessThanOrEqualTo(5000);
    }

    // ---- Phase 02 (FilterBug): Vektor- und Lexikal-Treffer trennen ----

    @Test
    void reIterateRespectsConfiguredFloor() {
        SearchParams params = new SearchParams(10, 0.95);
        params.setMinScoreFloor(0.80);
        params.setGrowMaxResult(false);
        params.setLowerThresholdFirst(true);

        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.90, offset(1e-9));
        assertThat(params.isAbort()).isFalse();
        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.85, offset(1e-9));
        enrichment.reIterate(params);
        assertThat(params.getMinScore()).isCloseTo(0.80, offset(1e-9));
        assertThat(params.isAbort()).isFalse();
        enrichment.reIterate(params);

        // At the floor there is no movement left: abort, and never descend below the floor.
        assertThat(params.getMinScore()).isCloseTo(0.80, offset(1e-9));
        assertThat(params.isAbort()).isTrue();
        assertThat(params.getFallbackRounds()).isEqualTo(3);
    }

    @Test
    void reIterateDefaultFloorKeepsLegacyBehaviour() {
        SearchParams params = new SearchParams(20, 0.50);   // default floor 0.5, legacy order

        enrichment.reIterate(params);

        assertThat(params.getMinScore()).isCloseTo(0.45, offset(1e-9));
        assertThat(params.isAbort()).isTrue();
    }

    @Test
    void reIterateLowerThresholdBeforeGrowing() {
        SearchParams params = new SearchParams(8, 0.95);
        params.setMinScoreFloor(0.80);
        params.setGrowMaxResult(true);
        params.setLowerThresholdFirst(true);

        enrichment.reIterate(params);

        assertThat(params.getMaxResult()).isEqualTo(8);   // no growth: the threshold descends first
        assertThat(params.getMinScore()).isCloseTo(0.90, offset(1e-9));
        assertThat(params.getFallbackRounds()).isEqualTo(1);
    }

    @Test
    void lexicalOnlyHitsDoNotValidateVectorSearch() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of());   // nothing above the threshold
        dao.setLexicalResults(List.of(
                new ScoredChunk(chunk("l1", "src/main/java/Lexical.java", "LEXICAL-CONTENT"), 3.0)));

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(10, 0.95);
        params.setMinScoreFloor(0.80);
        params.setRequireVectorHit(true);
        params.setGrowMaxResult(false);
        params.setLowerThresholdFirst(true);

        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", List.of(), params,
                withDao::reIterate, c -> c, true, s -> s.length() > 0);

        // The lexical hit renders a non-empty context, but the vector channel is empty:
        // the ladder runs to the floor and aborts instead of stopping at 0.95.
        assertThat(outcome.aborted()).isTrue();
        assertThat(outcome.vectorHits()).isZero();
        assertThat(outcome.lexicalHits()).isEqualTo(1);
        assertThat(outcome.effectiveMinScore()).isCloseTo(0.80, offset(1e-9));
        assertThat(outcome.fallbackRounds()).isEqualTo(3);
        assertThat(outcome.context()).contains("kein valider Kontext");
    }

    @Test
    void vectorHitValidatesEvenWithEmptyRendering() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("v1", "src/main/java/Vector.java", "VECTOR-CONTENT"), 0.96)));

        GoldenRetriever emptyRendering = new GoldenRetriever() {
            @Override
            public StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks,
                                                         SearchParams params, Function<String, Boolean>... contextValidators) {
                return new StringBuilder();   // e.g. the content budget skipped the output
            }

            @Override
            public List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks,
                                                      Function<String, Boolean>... contextValidators) {
                return List.of();
            }
        };
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(emptyRendering)));

        SearchParams params = new SearchParams(10, 0.95);
        params.setMinScoreFloor(0.80);
        params.setRequireVectorHit(true);
        params.setGrowMaxResult(false);
        params.setLowerThresholdFirst(true);

        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", List.of(), params,
                withDao::reIterate, c -> c, true, s -> true);

        // A vector hit above the threshold validates the search even though the rendered
        // context is empty: the vector channel, not the rendering, decides.
        assertThat(outcome.aborted()).isFalse();
        assertThat(outcome.hasVectorHit()).isTrue();
        assertThat(outcome.vectorHits()).isEqualTo(1);
        assertThat(outcome.isEmpty()).isTrue();
    }

    @Test
    void testOnlyVectorHitDoesNotValidateWhenTestsExcluded() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("v1", "src/test/java/VectorTest.java", "VECTOR-TEST-CONTENT"), 0.96)));

        GoldenRetriever emptyRendering = new GoldenRetriever() {
            @Override
            public StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks,
                                                         SearchParams params, Function<String, Boolean>... contextValidators) {
                return new StringBuilder();   // the test hit is filtered out, so nothing renders
            }

            @Override
            public List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks,
                                                      Function<String, Boolean>... contextValidators) {
                return List.of();
            }
        };
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(emptyRendering)));

        SearchParams params = new SearchParams(10, 0.95);
        params.setMinScoreFloor(0.80);
        params.setRequireVectorHit(true);
        params.setGrowMaxResult(false);
        params.setLowerThresholdFirst(true);

        // includeTests=false (7th arg) + a lenient validator (s -> true): the rendered context
        // is empty but validatorsPass stays true, so only the vector channel can decide. The
        // sole vector hit is a test file, so after the includeTests filter there is no usable
        // vector hit and the ladder must run to the floor instead of validating on it.
        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", List.of(), params,
                withDao::reIterate, c -> c, false, s -> true);

        assertThat(outcome.aborted()).isTrue();
        assertThat(outcome.vectorHits()).isZero();
        assertThat(outcome.effectiveMinScore()).isCloseTo(0.80, offset(1e-9));
        assertThat(outcome.fallbackRounds()).isEqualTo(3);
        assertThat(outcome.context()).contains("kein valider Kontext");
    }

    @Test
    void defaultsKeepLegacyOutput() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(mixedHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String enriched = withDao.enrich("test", "query", 0.85, 20, ContentLevel.FULL, false, Map.of(), 0, false, false);
        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", 0.85, 20, ContentLevel.FULL, false, Map.of(), 0, false, false);

        // The production header is locale-dependent (%.2f via .formatted) — mirror it exactly.
        String header = String.format(Locale.getDefault(), "Effektive Similarity-Schwelle: %.2f (%d Fallbacks)\n", 0.85, 0);
        assertThat(enriched).startsWith(header);
        assertThat(outcome.context()).isEqualTo(enriched.substring(header.length()));
        assertThat(outcome.aborted()).isFalse();
        assertThat(outcome.vectorHits()).isEqualTo(2);   // the two main chunks; includeTests=false filters the test chunks
        assertThat(outcome.lexicalHits()).isZero();
    }

    // ---- Phase 03b: bestVectorScore ----

    @Test
    void outcomeReportsBestVectorScore() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("v1", "src/main/java/A.java", "A-CONTENT"), 0.80),
                new ScoredChunk(chunk("v2", "src/main/java/B.java", "B-CONTENT"), 0.90),
                new ScoredChunk(chunk("v3", "src/test/java/ATest.java", "TEST-CONTENT"), 0.99)));

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(new ContentRetriever())));

        SearchParams params = new SearchParams(10, 0.80);
        params.setMinScoreFloor(0.80);
        params.setRequireVectorHit(true);
        params.setGrowMaxResult(false);
        params.setLowerThresholdFirst(true);

        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", List.of(), params,
                withDao::reIterate, c -> c, false, s -> s.length() > 0);

        // includeTests=false: the 0.99 test hit is filtered out, so the best score is the
        // maximum of the remaining main hits (0.90), not the test hit.
        assertThat(outcome.aborted()).isFalse();
        assertThat(outcome.vectorHits()).isEqualTo(2);
        assertThat(outcome.bestVectorScore()).isCloseTo(0.90, offset(1e-9));
    }

    // ---- remaining branches: getters, empty contexts, dedup, null filters, fallbacks ----

    @Test
    void gettersExposeConfiguredBudgets() {
        assertThat(enrichment.getMaxContentLength()).isEqualTo(50000);
        assertThat(enrichment.getMaxChunksPerFile()).isEqualTo(3);
    }

    @Test
    void threeArgEnrichWithNoHitsAborts() {
        // no vector and no lexical hit: the rendered context stays empty, so the
        // length validator fails and the ladder runs to the floor
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of());

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(new ContentRetriever())));

        String result = withDao.enrich("test", "query", true);

        assertThat(result).contains("kein valider Kontext");
    }

    @Test
    void tenArgEnrichOutcomeWithNoHitsAborts() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of());

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(new ContentRetriever())));

        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", 0.85, 20,
                ContentLevel.FULL, false, Map.of(), 0, false, false);

        assertThat(outcome.aborted()).isTrue();
    }

    @Test
    void nullVectorFiltersAreTreatedAsEmpty() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("v1", "src/main/java/A.java", "A-CONTENT"), 0.9)));

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(new ContentRetriever())));

        String result = withDao.enrich("test", "query", 0.85, 20, ContentLevel.FULL, false, null);

        assertThat(result).contains("A-CONTENT");
    }

    @Test
    void deduplicateKeepsOneEntryPerChunkIdWithBestScore() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("dup", "src/A.java", "A-LOW"), 0.90),
                new ScoredChunk(chunk("dup", "src/A.java", "A-HIGH"), 0.95),
                new ScoredChunk(chunk("other", "src/B.java", "B-CONTENT"), 0.90)));

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(10, 0.85);
        params.setDeduplicate(true);
        withDao.enrich("test", "query", List.of(), params, sp -> sp, c -> c, true, s -> s.length() > 0);

        assertThat(retriever.captured()).extracting(sc -> sc.chunk().getId())
                .containsExactly("dup", "other");
        assertThat(retriever.captured().get(0).score()).isEqualTo(0.95);   // the higher score wins
    }

    @Test
    void noValidatorsValidateOnAnyHit() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(chunk("v1", "src/main/java/A.java", "A-CONTENT"), 0.9)));

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(new ContentRetriever())));

        // no contextValidator varargs: validity falls back to "any relevant chunk at all"
        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", List.of(),
                new SearchParams(10, 0.85), withDao::reIterate, c -> c, true);

        assertThat(outcome.aborted()).isFalse();
    }

    @Test
    void noValidatorsAbortWithoutHits() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of());

        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(new ContentRetriever())));

        EnrichmentOutcome outcome = withDao.enrichOutcome("test", "query", List.of(),
                new SearchParams(10, 0.85), withDao::reIterate, c -> c, true);

        assertThat(outcome.aborted()).isTrue();
    }

    @Test
    void unsupportedVectorSearchFallsBackToFindRelevant() {
        // a store without vector support (the interface default throws): the enrichment must
        // fall back to the legacy findRelevant channel
        PxChunk fallbackChunk = chunk("legacy", "src/Legacy.java", "LEGACY-CONTENT");
        PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
        ref.setProjectName("test");
        ref.setDefault(true);
        PxChunkDao legacyDao = new PxChunkDao() {
            @Override
            public PrjXPEmbeddingStoreReference getStoreReference() {
                return ref;
            }

            @Override
            public List<PxChunk> findById(String id) {
                return List.of();
            }

            @Override
            public List<PxChunk> findByMetaData(Map<String, String> metaData) {
                return List.of();
            }

            @Override
            public List<PxChunk> findRelevant(String question, int maxResults, double minScore) {
                return List.of(fallbackChunk);
            }

            @Override
            public Stream<PxChunk> findAll() {
                return Stream.empty();
            }
        };

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(legacyDao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", List.of(),
                new SearchParams(10, 0.85), sp -> sp, c -> c, true, s -> s.length() > 0);

        assertThat(result).contains("LEGACY-CONTENT");
    }

    @Test
    void fusionSkipsHitsWithMissingIds() {
        // a null chunk, a null id and a blank id must be skipped by the fusion (items/addById),
        // not crash it
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of(
                new ScoredChunk(null, 0.9),
                new ScoredChunk(chunk(null, "src/NullId.java", "NULL-ID-CONTENT"), 0.9),
                new ScoredChunk(chunk("  ", "src/BlankId.java", "BLANK-ID-CONTENT"), 0.9),
                new ScoredChunk(chunk("real", "src/Real.java", "REAL-CONTENT"), 0.9)));
        dao.setLexicalResults(List.of(
                new ScoredChunk(chunk("lex", "src/Lex.java", "LEX-CONTENT"), 3.0)));

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        String result = withDao.enrich("test", "query", List.of(),
                new SearchParams(10, 0.85), sp -> sp, c -> c, true, s -> s.length() > 0);

        assertThat(result).contains("REAL-CONTENT").contains("LEX-CONTENT");
        assertThat(result).doesNotContain("BLANK-ID-CONTENT").doesNotContain("NULL-ID-CONTENT");
    }

    @Test
    void deduplicateSkipsMissingIdsAndKeepsFirstOnTiedScores() {
        // prefetched chunks with a null chunk, a null id and a blank id are dropped by the
        // dedup; two prefetched chunks with the same id keep the first (tied scores)
        List<PxChunk> prefetched = new ArrayList<>();
        prefetched.add(null);
        prefetched.add(chunk(null, "src/NullId.java", "NULL-ID-PREFETCHED"));
        prefetched.add(chunk("  ", "src/Blank.java", "BLANK-PREFETCHED"));
        prefetched.add(chunk("dup", "src/Dup.java", "DUP-FIRST"));
        prefetched.add(chunk("dup", "src/Dup.java", "DUP-SECOND"));

        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(List.of());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(10, 0.85);
        params.setDeduplicate(true);
        String result = withDao.enrich("test", "query", prefetched, params, sp -> sp, c -> c, true, s -> s.length() > 0);

        assertThat(result).contains("DUP-FIRST").doesNotContain("DUP-SECOND");
        assertThat(retriever.captured()).hasSize(1);
        assertThat(retriever.captured().get(0).chunk().getContent()).isEqualTo("DUP-FIRST");
    }

    @Test
    void nonPositiveMaxResultDisablesFileCap() {
        FakeChunkDao dao = new FakeChunkDao("test");
        dao.setVectorResults(threeFileHits());

        ContentRetriever retriever = new ContentRetriever();
        var withDao = new GRPromptEnrichment(
                new PxChunkDaoProvider(List.of(dao)),
                new RetrieverRegistry(new LanguagePackRegistry(List.of(), List.of()), List.of(retriever)));

        SearchParams params = new SearchParams(0, 0.85);   // maxResult 0 -> the file cap is disabled
        withDao.enrich("test", "query", List.of(), params, sp -> sp, c -> c, true, s -> s.length() > 0);

        assertThat(retriever.captured()).hasSize(3);   // all files kept
    }

    @Test
    void reIterateAtFloorGrowsMaxResultWhenLowerThresholdFirst() {
        // at the floor the threshold cannot descend; with lowerThresholdFirst the growth of
        // maxResult is the only movement left
        SearchParams params = new SearchParams(8, 0.50);   // default floor 0.5
        params.setLowerThresholdFirst(true);

        enrichment.reIterate(params);

        assertThat(params.getMaxResult()).isEqualTo(10);
        assertThat(params.getMinScore()).isCloseTo(0.50, offset(1e-9));   // never below the floor
        assertThat(params.isAbort()).isFalse();
    }

    private static class FakeChunkDao implements PxChunkDao {
        private final PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
        private List<ScoredChunk> vectorResults;
        private List<ScoredChunk> lexicalResults = List.of();

        FakeChunkDao(String projectName) {
            ref.setProjectName(projectName);
        }

        void setVectorResults(List<ScoredChunk> results) {
            this.vectorResults = results;
        }

        void setLexicalResults(List<ScoredChunk> results) {
            this.lexicalResults = results;
        }

        @Override
        public PrjXPEmbeddingStoreReference getStoreReference() {
            return ref;
        }

        @Override
        public List<PxChunk> findById(String id) {
            return List.of();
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
            return Stream.empty();
        }

        @Override
        public List<ScoredChunk> searchVector(String query, Map<String, String> filters, int limit) {
            if (vectorResults == null) {
                throw new UnsupportedOperationException("Vector search is not supported by this store");
            }
            return vectorResults;
        }

        @Override
        public List<ScoredChunk> searchCandidates(String query, Map<String, String> filters, int limit) {
            return lexicalResults;
        }
    }

    private static class CapturingRetriever implements GoldenRetriever {
        private List<ScoredChunk> captured = List.of();

        List<ScoredChunk> captured() {
            return captured;
        }

        @Override
        public StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks, SearchParams params, Function<String, Boolean>... contextValidators) {
            this.captured = chunks;
            return new StringBuilder("captured");
        }

        @Override
        public List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks, Function<String, Boolean>... contextValidators) {
            return List.of();
        }
    }

    private static class ContentRetriever implements GoldenRetriever {
        private List<ScoredChunk> captured = List.of();

        List<ScoredChunk> captured() {
            return captured;
        }

        @Override
        public StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks, SearchParams params, Function<String, Boolean>... contextValidators) {
            this.captured = chunks;
            StringBuilder sb = new StringBuilder();
            for (ScoredChunk sc : chunks) {
                if (sc.chunk().getContent() != null) {
                    sb.append(sc.chunk().getContent());
                }
            }
            return sb;
        }

        @Override
        public List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks, Function<String, Boolean>... contextValidators) {
            return List.of();
        }
    }

    private static class ParamsCapturingRetriever implements GoldenRetriever {
        private SearchParams capturedParams;

        SearchParams capturedParams() {
            return capturedParams;
        }

        @Override
        public StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks, SearchParams params, Function<String, Boolean>... contextValidators) {
            this.capturedParams = params;
            return new StringBuilder("captured");
        }

        @Override
        public List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks, Function<String, Boolean>... contextValidators) {
            return List.of();
        }
    }

    private static class FixedRetriever implements GoldenRetriever {
        private final String content;

        FixedRetriever(String content) {
            this.content = content;
        }

        @Override
        public StringBuilder buildPromptForFindings(String projectName, List<ScoredChunk> chunks, SearchParams params, Function<String, Boolean>... contextValidators) {
            return new StringBuilder(content);
        }

        @Override
        public List<SearchHit> retrieveSearchHits(String projectName, List<ScoredChunk> chunks, Function<String, Boolean>... contextValidators) {
            return List.of();
        }
    }
}
