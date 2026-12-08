package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Accessor/equals/hashCode/toString coverage for the plugin-local {@link ChunkNode}
 * port (the prompt-session tests exercise the tree logic, not the bean surface).
 */
class ChunkNodeTest {

    private static final Function<String, PxChunk> READER = id -> null;

    private static PxChunk chunk(String id) {
        return PxChunk.create(c -> c.setId(id));
    }

    @Test
    void constructorAndAccessorsRoundTrip() {
        ChunkNode node = new ChunkNode("a", "classFrame", READER);

        assertThat(node.getChunkID()).isEqualTo("a");
        assertThat(node.getType()).isEqualTo("classFrame");
        assertThat(node.getChunkReader()).isSameAs(READER);
        assertThat(node.getParent()).isNull();
        assertThat(node.getRootRank()).isEqualTo(0.0);
        assertThat(node.getChildIDs()).isEmpty();
        assertThat(node.getChilds()).isEmpty();

        node.setChunkID("b");
        node.setType("method");
        node.setChunkReader(READER);
        node.setRootRank(1.5);
        node.setChildIDs(new HashSet<>(List.of("c")));
        node.setChilds(new ArrayList<>());

        assertThat(node.getChunkID()).isEqualTo("b");
        assertThat(node.getType()).isEqualTo("method");
        assertThat(node.getChunkReader()).isSameAs(READER);
        assertThat(node.getRootRank()).isEqualTo(1.5);
        assertThat(node.getChildIDs()).containsExactly("c");
        assertThat(node.getChilds()).isEmpty();
    }

    @Test
    void getChunkAppliesTheReaderToTheChunkId() {
        Function<String, PxChunk> reader = id -> chunk("read:" + id);
        ChunkNode node = new ChunkNode("a", "method", reader);

        assertThat(node.getChunk().getId()).isEqualTo("read:a");
    }

    @Test
    void addChildReparentsAChildThatAlreadyHasAnotherParent() {
        ChunkNode oldParent = new ChunkNode("old", "classFrame", READER);
        ChunkNode newParent = new ChunkNode("new", "classFrame", READER);
        ChunkNode child = new ChunkNode("c", "method", READER);
        oldParent.addChild(child);

        newParent.addChild(child);

        assertThat(oldParent.getChilds()).isEmpty();
        assertThat(newParent.getChilds()).containsExactly(child);
        assertThat(child.getParent()).isSameAs(newParent);
    }

    @Test
    void rootWalksUpTheParentChain() {
        ChunkNode root = new ChunkNode("a", "classFrame", READER);
        ChunkNode mid = new ChunkNode("b", "method", READER);
        ChunkNode leaf = new ChunkNode("c", "method", READER);
        root.addChild(mid);
        mid.addChild(leaf);

        assertThat(leaf.root()).isSameAs(root);
        assertThat(root.root()).isSameAs(root);
    }

    @Test
    void rankOnlyAccumulatesOnRootNodesAndClampsTheSimilarityScore() {
        TypeScriptRankingService rankingService = new TypeScriptRankingService();
        ChunkNode root = new ChunkNode("a", "classFrame", READER);
        ChunkNode child = new ChunkNode("b", "method", READER);
        root.addChild(child);
        PxChunk hit = PxChunk.create(c -> {
            c.setId("b");
            c.setContent("abc");
            c.getMetadata().put("typescript_code_section", "method");   // rank 30.0 (10 * 3)
        });

        child.rank(hit, rankingService, 1.0);
        assertThat(child.getRootRank()).isEqualTo(0.0);   // non-root: no accumulation

        root.rank(hit, rankingService, 2.5);
        double afterClamp = root.getRootRank();
        assertThat(afterClamp).isEqualTo(30.0);   // 30.0 * min(1.0, 2.5)

        root.rank(hit, rankingService, -1.0);
        assertThat(root.getRootRank()).isEqualTo(30.0);   // 30.0 * max(0.0, -1.0) adds nothing

        root.rank(hit, rankingService);
        assertThat(root.getRootRank()).isEqualTo(60.0);   // 2-arg overload defaults to 1.0
        assertThat(root.rank(hit, rankingService)).isSameAs(root);
    }

    @Test
    void equalsHashCodeAndToStringBehaveLikeTheLombokOriginal() {
        ChunkNode a = new ChunkNode("a", "classFrame", READER);
        ChunkNode b = new ChunkNode("a", "classFrame", READER);
        ChunkNode other = new ChunkNode("b", "method", READER);

        assertThat(a).isEqualTo(a);
        assertThat(a).isEqualTo(b);
        assertThat(a.hashCode()).isEqualTo(b.hashCode());
        assertThat(a).isNotEqualTo(other);
        assertThat(a).isNotEqualTo(null);
        assertThat(a).isNotEqualTo("a");

        assertThat(a.toString()).contains("chunkID=a").contains("type=classFrame");
        assertThat(a.toString()).doesNotContain("parent").doesNotContain("chunkReader");
    }
}
