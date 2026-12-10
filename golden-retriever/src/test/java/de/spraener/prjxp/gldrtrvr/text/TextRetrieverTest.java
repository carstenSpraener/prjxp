package de.spraener.prjxp.gldrtrvr.text;

import de.spraener.prjxp.common.config.PrjXPEmbeddingStoreReference;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.retrieval.SearchParams;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TextRetrieverTest {
    private final PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
    private final Map<String, List<PxChunk>> db = new HashMap<>();
    private final PxChunkDao dao = new PxChunkDao() {
        @Override
        public PrjXPEmbeddingStoreReference getStoreReference() {
            return ref;
        }

        @Override
        public List<PxChunk> findById(String id) {
            // Return a mutable copy: PxChunk.combine sorts the list in place (like the Lucene DAO).
            List<PxChunk> chunks = db.get(id);
            return chunks == null ? null : new java.util.ArrayList<>(chunks);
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
    };
    private final TextRetriever retriever = new TextRetriever(new PxChunkDaoProvider(List.of(dao)));
    private final SearchParams sp = new SearchParams(20, 0.85);

    @BeforeEach
    void setUp() {
        ref.setProjectName("default");
        ref.setDefault(true);
        db.clear();
    }

    private PxChunk textChunk(String id, String file, String content, int part, int total) {
        return PxChunk.create(
                c -> c.setId(id),
                c -> c.setMimeType(TextRetriever.MIME),
                c -> c.setFile(file),
                c -> c.setContent(content),
                c -> c.setPart(part),
                c -> c.setTotal(total),
                c -> c.getMetadata().put(PxChunk.PXCHUNK_TYPE, PxChunk.TEXT_MARKER));
    }

    @Test
    void textChunkIsPresentedAsPlainTextExcerpt() {
        PxChunk chunk = textChunk("foo.rst:text", "docs/foo.rst", "Hello world\nSecond line", 0, 1);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp).toString();

        assertThat(prompt).contains("## Textauszug aus docs/foo.rst:");
        assertThat(prompt).contains("Hello world\nSecond line");
    }

    /**
     * A prose pack (mathematics, law, ...) brings its own MIME type. The generic text retriever
     * is the one that presents prose as-is, so it must serve those chunks too - otherwise the
     * vector search finds them (best score 0.90 on a real textbook) and the context stays empty
     * because no retriever claims the MIME.
     */
    @Test
    void prosePackChunksArePresented() {
        LanguagePack prosePack = mock(LanguagePack.class);
        when(prosePack.language()).thenReturn("mathematics");
        when(prosePack.mimeType()).thenReturn("text/x-mathematics");
        when(prosePack.prose()).thenReturn(true);
        LanguagePackRegistry packs = mock(LanguagePackRegistry.class);
        when(packs.all()).thenReturn(List.of(prosePack));

        TextRetriever withPacks = new TextRetriever(
                new PxChunkDaoProvider(List.of(dao)), packs);
        PxChunk chunk = PxChunk.create(
                c -> c.setId("kapitel.tex:math"),
                c -> c.setMimeType("text/x-mathematics"),
                c -> c.setFile("kapitel.tex"),
                c -> c.setContent("Satz 1.1 Sei f stetig."),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put(PxChunk.PXCHUNK_TYPE, PxChunk.TEXT_MARKER));

        String prompt = withPacks
                .buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp)
                .toString();

        assertThat(prompt).contains("Satz 1.1 Sei f stetig.");
    }

    /** A code MIME must never be rendered by the prose retriever, pack or not. */
    @Test
    void codePackChunksAreNotPresented() {
        LanguagePack codePack = mock(LanguagePack.class);
        when(codePack.language()).thenReturn("java");
        when(codePack.mimeType()).thenReturn("text/x-java-code");
        when(codePack.prose()).thenReturn(false);
        LanguagePackRegistry packs = mock(LanguagePackRegistry.class);
        when(packs.all()).thenReturn(List.of(codePack));

        TextRetriever withPacks = new TextRetriever(
                new PxChunkDaoProvider(List.of(dao)), packs);
        PxChunk chunk = PxChunk.create(
                c -> c.setId("Foo.java:1"),
                c -> c.setMimeType("text/x-java-code"),
                c -> c.setFile("Foo.java"),
                c -> c.setContent("class Foo {}"),
                c -> c.setPart(0),
                c -> c.setTotal(1));

        String prompt = withPacks
                .buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp)
                .toString();

        assertThat(prompt).isEmpty();
    }

    @Test
    void nonTextChunkIsIgnored() {
        PxChunk mdChunk = PxChunk.create(
                c -> c.setId("foo.md"),
                c -> c.setMimeType("text/markdown"),
                c -> c.setFile("docs/foo.md"),
                c -> c.setContent("# Heading"),
                c -> c.setPart(0),
                c -> c.setTotal(1));

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(mdChunk, 0.9)), sp).toString();

        assertThat(prompt).isEmpty();
    }

    @Test
    void missingPartsAreLoadedFromStoreAndCombined() {
        // Two parts of the same file (same ID); only part 0 is in the findings.
        PxChunk part0 = textChunk("foo.rst:text", "docs/foo.rst", "line1\nline2\n", 0, 2);
        PxChunk part1 = textChunk("foo.rst:text", "docs/foo.rst", "line3\nline4", 1, 2);
        db.put("foo.rst:text", List.of(part0, part1));

        // Only part 0 is retrieved; the retriever loads part 1 from the store and recombines.
        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(part0, 0.9)), sp).toString();

        assertThat(prompt).contains("## Textauszug aus docs/foo.rst:");
        assertThat(prompt).contains("line1\nline2\nline3\nline4");   // the whole file, recombined
    }

    @Test
    void textChunkWithGeneratedAtShowsFreshnessNote() {
        PxChunk chunk = textChunk("foo.rst:text", "docs/foo.rst", "Hello world", 0, 1);
        chunk.getMetadata().put("generated_at", "1700000000000");

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp).toString();

        assertThat(prompt).contains("Index-Stand");
    }

    @Test
    void textChunkWithoutGeneratedAtHasNoFreshnessNote() {
        PxChunk chunk = textChunk("foo.rst:text", "docs/foo.rst", "Hello world", 0, 1);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp).toString();

        assertThat(prompt).doesNotContain("Index-Stand");
    }

    @Test
    void contentOverBudgetIsTruncatedWithNotice() {
        SearchParams tinyBudget = new SearchParams(20, 0.85);
        tinyBudget.setMaxContentLength(20);   // tiny budget
        PxChunk chunk = textChunk("big.rst:text", "docs/big.rst", "x".repeat(100), 0, 1);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), tinyBudget).toString();

        assertThat(prompt).doesNotContain("x".repeat(100));
        assertThat(prompt).contains("Groessenlimit");
    }

    // ---- Phase 03b: doc-chunk windowing (vectorSearch path) ----

    // 22 KB text/plain chunk -> windowed + marker, full content not in the prompt
    @Test
    void largeTextChunkIsWindowedWithMarker() {
        String content = "lorem ipsum dolor\n".repeat(1200);   // ~21.6 KB
        PxChunk chunk = textChunk("big.rst:text", "docs/big.rst", content, 0, 1);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp).toString();

        assertThat(prompt).contains("readFile(\"docs/big.rst\")");
        assertThat(prompt).doesNotContain(content);
        assertThat(prompt.length()).isLessThan(content.length());
    }

    // 1 KB text/plain chunk (< docMaxChars) -> unchanged, no marker
    @Test
    void smallTextChunkIsUnchangedWithoutMarker() {
        String content = "x\n".repeat(500);                            // 1000 chars < 2000
        PxChunk chunk = textChunk("small.rst:text", "docs/small.rst", content, 0, 1);

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp).toString();

        assertThat(prompt).contains(content);
        assertThat(prompt).doesNotContain("readFile");
    }

    // ---- Phase 03c: doc-specific content budget (vectorSearch path) ----

    /** 8 text/plain docs of ~2.2 KB each (all > docMaxChars, so each is windowed to ~2 KB). */
    private List<ScoredChunk> eightTextDocs() {
        List<ScoredChunk> chunks = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            String content = "lorem ipsum dolor\n".repeat(123);   // 2214 chars > docMaxChars (2000)
            PxChunk chunk = textChunk("doc" + i + ".rst:text", "docs/doc" + i + ".rst", content, 0, 1);
            db.put("doc" + i + ".rst:text", List.of(chunk));
            chunks.add(new ScoredChunk(chunk, 0.9));
        }
        return chunks;
    }

    // 8 windowed docs with the 50 KB code budget -> the 8 KB doc cap applies, not the code budget
    @Test
    void docBudgetCapsTotalDocVolume() {
        SearchParams params = new SearchParams(20, 0.85);
        params.setMaxContentLength(50000);

        String prompt = retriever.buildPromptForFindings("default", eightTextDocs(), params).toString();

        assertThat(prompt.length())
                .as("8 windowed docs must be capped at docMaxContentLength + skip marker")
                .isLessThanOrEqualTo(8000 + 200);
        assertThat(prompt).contains("Groessenlimit");
        // each windowed doc is > 2 KB, so only 3 fit into the 8 KB budget
        // (the windowing marker appears once per included doc)
        assertThat(prompt.split("readFile\\(", -1).length - 1).isEqualTo(3);
    }

    // maxContentLength smaller than the doc cap -> the smaller value wins (min behavior)
    @Test
    void smallerMaxContentLengthWinsOverDocCap() {
        SearchParams params = new SearchParams(20, 0.85);
        params.setMaxContentLength(5000);

        String prompt = retriever.buildPromptForFindings("default", eightTextDocs(), params).toString();

        assertThat(prompt.length()).isLessThanOrEqualTo(5000 + 200);
        assertThat(prompt).contains("Groessenlimit");
    }

    // 8 x 2.2 KB docs -> total prompt < 10 KB (was ~18 KB before the doc budget)
    @Test
    void eightDocsStayBelowTenKb() {
        SearchParams params = new SearchParams(20, 0.85);
        params.setMaxContentLength(50000);

        String prompt = retriever.buildPromptForFindings("default", eightTextDocs(), params).toString();

        assertThat(prompt.length()).isLessThan(10_000);
    }

    // ---- Phase 02: POINTERS content level ----

    private SearchParams pointersParams() {
        SearchParams params = new SearchParams(20, 0.85);
        params.setContentLevel(ContentLevel.POINTERS);
        return params;
    }

    @Test
    void pointersLevelEmitsReadFileInsteadOfContent() {
        PxChunk chunk = textChunk("a.txt:text", "docs/a.txt", "BODY-MARKER", 0, 1);

        String pointersPrompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), pointersParams()).toString();

        assertThat(pointersPrompt).contains("→ readFile(\"docs/a.txt\")");
        assertThat(pointersPrompt).doesNotContain("BODY-MARKER");

        String fullPrompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), sp).toString();
        assertThat(fullPrompt).contains("BODY-MARKER");
    }

    @Test
    void pointersLevelUsesGraphNodeForDependencyChunk() {
        PxChunk chunk = PxChunk.create(
                c -> c.setId("de.example.Service.dependencies"),
                c -> c.setMimeType(TextRetriever.MIME),
                c -> c.setFile(null),
                c -> c.setParent("de.example.Service"),
                c -> c.setContent("BODY-MARKER"),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.getMetadata().put("java_code_section", "dependenciesInfo"));

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), pointersParams()).toString();

        assertThat(prompt).contains("→ graphNode(\"de.example.Service\")");
        assertThat(prompt).doesNotContain("BODY-MARKER");
        assertThat(prompt).doesNotContain("null");
    }

    @Test
    void pointersLevelOmitsChunkWithoutFileOrDependency() {
        PxChunk chunk = PxChunk.create(
                c -> c.setId("notes.txt:text"),
                c -> c.setMimeType(TextRetriever.MIME),
                c -> c.setFile(null),
                c -> c.setParent("notes.txt"),
                c -> c.setContent("BODY-MARKER"),
                c -> c.setPart(0),
                c -> c.setTotal(1));

        String prompt = retriever.buildPromptForFindings("default", List.of(new ScoredChunk(chunk, 0.9)), pointersParams()).toString();

        assertThat(prompt).doesNotContain("readFile");
        assertThat(prompt).doesNotContain("graphNode");
        assertThat(prompt).doesNotContain("BODY-MARKER");
    }

    @Test
    void pointersLevelEmitsEachTargetOnce() {
        PxChunk c1 = textChunk("a.txt:1", "docs/a.txt", "part one", 0, 1);
        PxChunk c2 = textChunk("a.txt:2", "docs/a.txt", "part two", 0, 1);

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(c1, 0.9), new ScoredChunk(c2, 0.8)), pointersParams()).toString();

        assertThat(prompt.split("→ readFile\\(", -1).length - 1).isEqualTo(1);
    }

    @Test
    void fusionOrderIsPreservedInsteadOfRawScoreOrder() {
        // The fused list puts the semantic hit first. Its cosine score (0.90) is numerically
        // SMALLER than the BM25 score of the lexical-only hit (6.5); a raw-score sort would
        // flip them and bury the better document — the "how to fade between scenes" failure.
        PxChunk semantic = textChunk("a.rst:text", "docs/a.rst", "semantic doc", 0, 1);
        PxChunk lexical = textChunk("b.rst:text", "docs/b.rst", "lexical doc", 0, 1);
        db.put("a.rst:text", List.of(semantic));
        db.put("b.rst:text", List.of(lexical));

        String prompt = retriever.buildPromptForFindings("default",
                List.of(new ScoredChunk(semantic, 0.90), new ScoredChunk(lexical, 6.5)),
                pointersParams()).toString();

        assertThat(prompt.indexOf("docs/a.rst"))
                .as("the fused order must survive the raw BM25 score")
                .isLessThan(prompt.indexOf("docs/b.rst"));
    }
}
