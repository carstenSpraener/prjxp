package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the {@link VisualBasicRankingService} combination contract:
 * {@code wBase*base + min(bGraph*weight, cap)} with the default
 * {@code GraphRerankConfig} ({@code bGraph=5.0, cap=5.0, wBase=1.0}).
 */
class VisualBasicRankingServiceTest {

    private final VisualBasicRankingService uut = new VisualBasicRankingService();

    private static PxChunk sectionChunk(String section) {
        return PxChunk.create(c -> c.getMetadata().put(VisualBasicCodeChunker.MDKEY_CODESECTION, section));
    }

    private static PxChunk sectionChunk(String section, String leidenWeight) {
        PxChunk chunk = sectionChunk(section);
        chunk.getMetadata().put(GraphMetadata.LEIDEN_WEIGHT, leidenWeight);
        return chunk;
    }

    @Test
    void methodWithLeidenWeightGetsTheGraphBonus() {
        // base 5 (method) + min(5*1.0, 5) = 5 + 5 = 10
        assertThat(uut.rank(sectionChunk("method", "1.0"))).isEqualTo(10.0);
    }

    @Test
    void methodWithoutLeidenWeightKeepsTheOldBaseRank() {
        // no weight -> modulator does not support -> weight 0 -> exactly the old base rank
        assertThat(uut.rank(sectionChunk("method"))).isEqualTo(5.0);
    }

    @Test
    void classFrameWithLeidenWeightGetsTheGraphBonus() {
        // base 2 (classFrame) + min(5*1.0, 5) = 2 + 5 = 7
        assertThat(uut.rank(sectionChunk("classFrame", "1.0"))).isEqualTo(7.0);
    }

    @Test
    void importsWithLeidenWeightGetsTheGraphBonus() {
        // base 1 (imports) + min(5*1.0, 5) = 1 + 5 = 6
        assertThat(uut.rank(sectionChunk("imports", "1.0"))).isEqualTo(6.0);
    }

    @Test
    void theGraphBonusIsCappedAtCap() {
        // base 5 (method) + min(5*2.0, 5) = 5 + min(10, 5) = 5 + 5 = 10 (capped, not 15)
        assertThat(uut.rank(sectionChunk("method", "2.0"))).isEqualTo(10.0);
    }

    @Test
    void aFractionalWeightScalesTheBonus() {
        // base 5 (method) + min(5*0.5, 5) = 5 + 2.5 = 7.5
        assertThat(uut.rank(sectionChunk("method", "0.5"))).isEqualTo(7.5);
    }

    @Test
    void aBlankOrUnparseableWeightContributesNoBonus() {
        assertThat(uut.rank(sectionChunk("method", ""))).isEqualTo(5.0);
        assertThat(uut.rank(sectionChunk("method", "   "))).isEqualTo(5.0);
        assertThat(uut.rank(sectionChunk("method", "not-a-number"))).isEqualTo(5.0);
    }

    @Test
    void aChunkWithoutAnyStrategySupportRanksZero() {
        // no visualbasic_code_section and no leiden_weight -> no base, no weight -> 0
        assertThat(uut.rank(PxChunk.create())).isEqualTo(0.0);
    }
}
