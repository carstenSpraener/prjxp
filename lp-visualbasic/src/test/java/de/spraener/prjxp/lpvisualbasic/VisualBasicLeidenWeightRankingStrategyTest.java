package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class VisualBasicLeidenWeightRankingStrategyTest {

    private final VisualBasicLeidenWeightRankingStrategy uut = new VisualBasicLeidenWeightRankingStrategy();

    private static PxChunk chunkWithLeidenWeight(String weight) {
        return PxChunk.create(c -> c.getMetadata().put(GraphMetadata.LEIDEN_WEIGHT, weight));
    }

    @Test
    void isAModulator() {
        assertThat(uut.isModulator()).isTrue();
    }

    @Test
    void supportsOnlyChunksCarryingALeidenWeight() {
        assertThat(uut.supports(chunkWithLeidenWeight("0.5"))).isTrue();
        assertThat(uut.supports(chunkWithLeidenWeight(""))).isTrue();   // key present, even if blank
        assertThat(uut.supports(PxChunk.create(c -> c.getMetadata().put("other_key", "x")))).isFalse();
        assertThat(uut.supports(PxChunk.create())).isFalse();
    }

    @Test
    void doesNotSupportNullChunkOrNullMetadata() {
        assertThat(uut.supports(null)).isFalse();
        PxChunk nullMetadata = PxChunk.create();
        nullMetadata.setMetadata(null);
        assertThat(uut.supports(nullMetadata)).isFalse();
    }

    @Test
    void ranksTheParsedLeidenWeight() {
        assertThat(uut.rank(chunkWithLeidenWeight("0.5"))).isEqualTo(0.5);
        assertThat(uut.rank(chunkWithLeidenWeight("1.0"))).isEqualTo(1.0);
        assertThat(uut.rank(chunkWithLeidenWeight(" 2.25 "))).isEqualTo(2.25);
    }

    @Test
    void ranksBlankOrUnparseableWeightAsZero() {
        assertThat(uut.rank(chunkWithLeidenWeight(""))).isEqualTo(0.0);
        assertThat(uut.rank(chunkWithLeidenWeight("   "))).isEqualTo(0.0);
        assertThat(uut.rank(chunkWithLeidenWeight("not-a-number"))).isEqualTo(0.0);
    }

    @Test
    void ranksNullChunkOrNullMetadataAsZero() {
        assertThat(uut.rank(null)).isEqualTo(0.0);
        PxChunk nullMetadata = PxChunk.create();
        nullMetadata.setMetadata(null);
        assertThat(uut.rank(nullMetadata)).isEqualTo(0.0);
    }
}
