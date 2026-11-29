package de.spraener.prjxp.gldrtrvr.code.typescript;

import de.spraener.prjxp.common.config.PrjXPEmbeddingStoreReference;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkNode;
import de.spraener.prjxp.gldrtrvr.chunks.ChunkRankingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link TypeScriptPromptSession} (no Spring context, no LLM calls):
 * root-forest construction, ranking, prompt building with budget and context
 * validators, chunk reading/caching and root access. Structurally the TypeScript
 * twin of {@code JavaPromptSession}.
 */
class TypeScriptPromptSessionTest {

    private final PrjXPEmbeddingStoreReference ref = new PrjXPEmbeddingStoreReference();
    private final Map<String, List<PxChunk>> db = new HashMap<>();
    private final AtomicInteger findByIdCalls = new AtomicInteger();
    private final PxChunkDao dao = new PxChunkDao() {
        @Override
        public PrjXPEmbeddingStoreReference getStoreReference() {
            return ref;
        }

        @Override
        public List<PxChunk> findById(String id) {
            findByIdCalls.incrementAndGet();
            // Mutable copy: PxChunk.combine sorts the list in place (like the Lucene DAO).
            List<PxChunk> chunks = db.get(id);
            return chunks == null ? null : new ArrayList<>(chunks);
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
    private final ChunkRankingService rankingService = mock(ChunkRankingService.class);
    private TypeScriptPromptSession session;

    @BeforeEach
    void setUp() {
        ref.setDefault(true);
        db.clear();
        findByIdCalls.set(0);
        session = new TypeScriptPromptSession(dao, rankingService);
    }

    private PxChunk tsChunk(String id, String file, String content, String parent) {
        return PxChunk.create(
                c -> c.setId(id),
                c -> c.setFile(file),
                c -> c.setContent(content),
                c -> c.setPart(0),
                c -> c.setTotal(1),
                c -> c.setParent(parent),
                c -> c.getMetadata().put("typescript_code_section", "classFrame"));
    }

    private void store(PxChunk... chunks) {
        for (PxChunk c : chunks) {
            db.computeIfAbsent(c.getId(), k -> new ArrayList<>()).add(c);
        }
    }

    /** Deterministic modifier: appends the chunk id in brackets. */
    private TypeScriptPromptSession.PromptModifier idModifier() {
        return (chunkDao, chunk, prompt) -> prompt + "[" + chunk.getId() + "]";
    }

    /** Deterministic modifier: appends the raw chunk content. */
    private TypeScriptPromptSession.PromptModifier contentModifier() {
        return (chunkDao, chunk, prompt) -> prompt + chunk.getContent();
    }

    // ---- constructor / @Data accessors ----

    @Test
    void constructorInitializesDefaultsAndAccessorsWork() {
        TypeScriptPromptSession s = new TypeScriptPromptSession(dao, rankingService);
        assertThat(s.getChunkDao()).isSameAs(dao);
        assertThat(s.getRankingService()).isSameAs(rankingService);
        assertThat(s.getMaxContentLength()).isEqualTo(50000);
        assertThat(s.getChunks()).isNull();
        assertThat(s.getRootForrest()).isEmpty();
        assertThat(s.getChunkStore()).isEmpty();

        s.setMaxContentLength(123);
        assertThat(s.getMaxContentLength()).isEqualTo(123);
        s.setChunks(List.of());
        assertThat(s.getChunks()).isEmpty();
        s.setChunkStore(new HashMap<>());
        assertThat(s.getChunkStore()).isEmpty();
        s.setRootForrest(new ArrayList<>());
        assertThat(s.getRootForrest()).isEmpty();

        assertThat(s).isEqualTo(s);
        assertThat(s.hashCode()).isEqualTo(s.hashCode());
        assertThat(s.toString()).isNotEmpty();
    }

    // ---- setChunks ----

    @Test
    void setChunksBuildsRootForestAndAccumulatesRank() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        PxChunk b = tsChunk("b", "/b.ts", "B", "a");
        store(a, b);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(b)).thenReturn(3.0);

        session.setChunks(List.of(a, b));

        assertThat(session.getChunks()).containsExactly(a, b);
        assertThat(session.getRootForrest()).hasSize(1);
        ChunkNode root = session.getRootForrest().get(0);
        assertThat(root.getChunkID()).isEqualTo("a");
        assertThat(root.getRootRank()).isEqualTo(4.0);   // 1.0 (a) + 3.0 (b, same root)
        assertThat(root.getChilds()).extracting(ChunkNode::getChunkID).containsExactly("b");
        assertThat(session.getRootChunks().toList()).extracting(PxChunk::getId).containsExactly("a");
    }

    @Test
    void setChunksChunkWithMissingParentBecomesOwnRoot() {
        PxChunk c = tsChunk("c", "/c.ts", "C", "missing");
        store(c);
        when(rankingService.rank(c)).thenReturn(2.0);

        session.setChunks(List.of(c));

        // findRootForChunk: parent not in forest and readChunk("missing") == null -> null;
        // buildGraphToRoot: parent absent in DAO -> parent reset, chunk becomes its own root.
        assertThat(session.getRootForrest()).hasSize(1);
        assertThat(session.getRootForrest().get(0).getChunkID()).isEqualTo("c");
        assertThat(session.getRootForrest().get(0).getRootRank()).isEqualTo(2.0);
        assertThat(c.getParent()).isNull();
    }

    @Test
    void setChunksChunkWithEmptyParentListBecomesOwnRoot() {
        PxChunk c = tsChunk("c", "/c.ts", "C", "empty");
        store(c);
        db.put("empty", List.of());
        when(rankingService.rank(c)).thenReturn(2.0);

        session.setChunks(List.of(c));

        assertThat(session.getRootForrest()).hasSize(1);
        assertThat(session.getRootForrest().get(0).getChunkID()).isEqualTo("c");
        assertThat(c.getParent()).isNull();
    }

    @Test
    void setChunksBuildsGraphToRootWhenChildArrivesFirst() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        PxChunk b = tsChunk("b", "/b.ts", "B", "a");
        PxChunk c = tsChunk("c", "/c.ts", "C", "b");
        store(a, b, c);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(b)).thenReturn(1.0);
        when(rankingService.rank(c)).thenReturn(1.0);

        // c first: its parent chain is not in the forest yet, so the whole graph is
        // rebuilt from the DAO; b and a are then found inside that tree.
        session.setChunks(List.of(c, b, a));

        assertThat(session.getRootForrest()).hasSize(1);
        ChunkNode root = session.getRootForrest().get(0);
        assertThat(root.getChunkID()).isEqualTo("a");
        assertThat(root.getChilds()).extracting(ChunkNode::getChunkID).containsExactly("b");
        assertThat(root.getChilds().get(0).getChilds()).extracting(ChunkNode::getChunkID).containsExactly("c");
        assertThat(root.getRootRank()).isEqualTo(3.0);
    }

    @Test
    void setChunksByScoreAppliesSimilarityScoreToRank() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        store(a);
        when(rankingService.rank(a)).thenReturn(2.0);

        session.setChunksByScore(List.of(new ScoredChunk(a, 0.5)));

        assertThat(session.getChunks()).containsExactly(a);
        assertThat(session.getRootForrest()).hasSize(1);
        assertThat(session.getRootForrest().get(0).getRootRank()).isEqualTo(1.0);   // 2.0 * 0.5

        // a child of the first chunk: found in the existing forest, so no new root is added
        PxChunk b = tsChunk("b", "/b.ts", "B", "a");
        store(b);
        when(rankingService.rank(b)).thenReturn(2.0);
        session.setChunksByScore(List.of(new ScoredChunk(a, 0.5), new ScoredChunk(b, 1.0)));

        assertThat(session.getRootForrest()).hasSize(1);
        assertThat(session.getRootForrest().get(0).getRootRank()).isEqualTo(3.0);   // 2.0*0.5 + 2.0*1.0
    }

    @Test
    void setChunksByScoreClampsScoreToUnitInterval() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        store(a);
        when(rankingService.rank(a)).thenReturn(2.0);

        session.setChunksByScore(List.of(new ScoredChunk(a, 2.5)));
        assertThat(session.getRootForrest().get(0).getRootRank()).isEqualTo(2.0);   // 2.0 * min(1.0, 2.5)

        session.setChunksByScore(List.of(new ScoredChunk(a, 0.0)));
        assertThat(session.getRootForrest()).hasSize(1);
        assertThat(session.getRootForrest().get(0).getRootRank()).isEqualTo(0.0);
    }

    // ---- buildPrompt ----

    @Test
    void buildPromptConcatenatesTreesSortedByRootRank() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        PxChunk b = tsChunk("b", "/b.ts", "B", null);
        store(a, b);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(b)).thenReturn(3.0);
        session.setChunks(List.of(a, b));

        String prompt = session.buildPrompt(idModifier());

        assertThat(prompt).isEqualTo("[b][a]");   // higher root rank first
    }

    @Test
    void buildPromptVisitsRootThenChildrenSortedById() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        PxChunk z = tsChunk("z", "/z.ts", "Z", "a");
        PxChunk m = tsChunk("m", "/m.ts", "M", "a");
        store(a, z, m);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(z)).thenReturn(1.0);
        when(rankingService.rank(m)).thenReturn(1.0);
        session.setChunks(List.of(a, z, m));

        String prompt = session.buildPrompt(idModifier());

        assertThat(prompt).isEqualTo("[a][m][z]");   // children visited in chunkID order
    }

    @Test
    void buildPromptSkipsTreesOverBudgetWithMarker() {
        PxChunk a = tsChunk("a", "/a.ts", "A".repeat(100), null);
        PxChunk b = tsChunk("b", "/b.ts", "B".repeat(100), null);
        store(a, b);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(b)).thenReturn(3.0);
        session.setChunks(List.of(a, b));
        session.setMaxContentLength(150);

        String prompt = session.buildPrompt(contentModifier());

        assertThat(prompt).startsWith("B".repeat(100));
        assertThat(prompt).doesNotContain("A");
        assertThat(prompt).contains("[weitere 1 Klassen wegen Groessenlimit nicht enthalten]");
    }

    @Test
    void buildPromptSkipsZeroRankTreesWithoutMarker() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        store(a);
        when(rankingService.rank(a)).thenReturn(0.0);
        session.setChunks(List.of(a));

        assertThat(session.buildPrompt(idModifier())).isEmpty();
    }

    @Test
    void buildPromptWithEmptyForestReturnsEmptyString() {
        session.setChunks(List.of());

        assertThat(session.buildPrompt(idModifier())).isEmpty();
    }

    @Test
    void buildPromptContextValidatorsAcceptRejectAndCombine() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        PxChunk b = tsChunk("b", "/b.ts", "B", null);
        store(a, b);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(b)).thenReturn(3.0);
        session.setChunks(List.of(a, b));

        // rejecting validator drops every tree
        assertThat(session.buildPrompt(idModifier(), ctx -> false)).isEmpty();

        // accepting validator keeps everything
        assertThat(session.buildPrompt(idModifier(), ctx -> true)).isEqualTo("[b][a]");

        // multiple validators are ANDed: one rejection is enough
        assertThat(session.buildPrompt(idModifier(), ctx -> true, ctx -> false)).isEmpty();

        // multiple validators, all accepting -> unchanged
        assertThat(session.buildPrompt(idModifier(), ctx -> true, ctx -> true)).isEqualTo("[b][a]");

        // per-tree validation: only the tree whose context matches survives
        assertThat(session.buildPrompt(idModifier(), ctx -> ctx.contains("b"))).isEqualTo("[b]");

        // explicit null validator array -> no validation at all
        assertThat(session.buildPrompt(idModifier(), (Function<String, Boolean>[]) null)).isEqualTo("[b][a]");
    }

    // ---- readChunk ----

    @Test
    void readChunkReturnsCombinedChunkAndCachesIt() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        store(a);

        PxChunk first = session.readChunk("a");

        assertThat(first).isNotNull();
        assertThat(first.getId()).isEqualTo("a");
        assertThat(first.getContent()).isEqualTo("A");
        assertThat(first.getFile()).isEqualTo("/a.ts");
        int callsAfterFirst = findByIdCalls.get();
        assertThat(session.getChunkStore()).containsKey("a");

        session.readChunk("a");
        assertThat(findByIdCalls.get())
                .as("second read must be served from the cache")
                .isEqualTo(callsAfterFirst);
    }

    @Test
    void readChunkReturnsNullForMissingOrEmptyChunk() {
        db.put("empty", List.of());

        assertThat(session.readChunk("missing")).isNull();
        assertThat(session.readChunk("empty")).isNull();
        assertThat(session.getChunkStore()).isEmpty();   // null results are not cached
    }

    // ---- getRootChunks ----

    @Test
    void getRootChunksReturnsOneRootPerTree() {
        PxChunk a = tsChunk("a", "/a.ts", "A", null);
        PxChunk b = tsChunk("b", "/b.ts", "B", null);
        PxChunk c = tsChunk("c", "/c.ts", "C", "a");
        store(a, b, c);
        when(rankingService.rank(a)).thenReturn(1.0);
        when(rankingService.rank(b)).thenReturn(2.0);
        when(rankingService.rank(c)).thenReturn(1.0);
        session.setChunks(List.of(a, b, c));

        assertThat(session.getRootChunks().toList())
                .extracting(PxChunk::getId)
                .containsExactly("a", "b");   // c is a child of a, not a root
    }
}
