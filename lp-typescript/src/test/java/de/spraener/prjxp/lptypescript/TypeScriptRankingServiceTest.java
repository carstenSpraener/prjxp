package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.config.GraphRerankConfig;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Unit tests for {@link TypeScriptRankingService}: the combination of base rank and
 * (optional) modulator with the graph-rerank weights, and the default constructor.
 */
class TypeScriptRankingServiceTest {

    private static PxChunk chunk(String id) {
        return PxChunk.create(c -> c.setId(id));
    }

    private static ChunkRankingStrategy base(double rank) {
        return new ChunkRankingStrategy() {
            @Override
            public boolean supports(PxChunk c) {
                return true;
            }

            @Override
            public double rank(PxChunk c) {
                return rank;
            }
        };
    }

    private static ChunkRankingStrategy modulator(double weight) {
        return new ChunkRankingStrategy() {
            @Override
            public boolean supports(PxChunk c) {
                return true;
            }

            @Override
            public double rank(PxChunk c) {
                return weight;
            }

            @Override
            public boolean isModulator() {
                return true;
            }
        };
    }

    private static GraphRerankConfig config(double wBase, double bGraph, double cap) {
        GraphRerankConfig cfg = new GraphRerankConfig();
        cfg.setWBase(wBase);
        cfg.setBGraph(bGraph);
        cfg.setCap(cap);
        return cfg;
    }

    @Test
    void noStrategiesYieldsZero() {
        TypeScriptRankingService service = new TypeScriptRankingService(List.of(), new GraphRerankConfig());

        assertThat(service.rank(chunk("a"))).isEqualTo(0.0);
    }

    @Test
    void baseStrategyIsWeightedByWBase() {
        TypeScriptRankingService service = new TypeScriptRankingService(List.of(base(2.0)), config(1.5, 5.0, 5.0));

        assertThat(service.rank(chunk("a"))).isEqualTo(3.0);   // 1.5 * 2.0 + min(5.0 * 0, 5.0)
    }

    @Test
    void modulatorAddsCappedGraphBonus() {
        TypeScriptRankingService service = new TypeScriptRankingService(
                List.of(base(2.0), modulator(1.0)), config(1.0, 5.0, 5.0));

        assertThat(service.rank(chunk("a"))).isEqualTo(7.0);   // 1.0 * 2.0 + min(5.0 * 1.0, 5.0)
    }

    @Test
    void modulatorBonusIsCapped() {
        TypeScriptRankingService service = new TypeScriptRankingService(
                List.of(base(1.0), modulator(2.0)), config(1.0, 5.0, 5.0));

        assertThat(service.rank(chunk("a"))).isEqualTo(6.0);   // 1.0 * 1.0 + min(5.0 * 2.0, 5.0)
    }

    @Test
    void unsupportedStrategiesAreIgnored() {
        ChunkRankingStrategy unsupported = new ChunkRankingStrategy() {
            @Override
            public boolean supports(PxChunk c) {
                return false;
            }

            @Override
            public double rank(PxChunk c) {
                return 99.0;
            }
        };
        TypeScriptRankingService service = new TypeScriptRankingService(List.of(unsupported), new GraphRerankConfig());

        assertThat(service.rank(chunk("a"))).isEqualTo(0.0);
    }

    @Test
    void onlyTheFirstBaseStrategyCounts() {
        TypeScriptRankingService service = new TypeScriptRankingService(
                List.of(base(1.0), base(2.0)), config(1.0, 5.0, 5.0));

        assertThat(service.rank(chunk("a"))).isEqualTo(1.0);
    }

    @Test
    void defaultConstructorRanksTypeScriptMethodChunks() {
        TypeScriptRankingService service = new TypeScriptRankingService();
        PxChunk method = PxChunk.create(c -> {
            c.setId("Foo.bar");
            c.setContent("abc");
            c.getMetadata().put("typescript_code_section", "method");
        });

        assertThat(service.rank(method)).isEqualTo(30.0);   // wBase=1.0 * 10 * 3, no modulator
    }

    @Test
    void defaultConstructorIgnoresForeignChunks() {
        TypeScriptRankingService service = new TypeScriptRankingService();

        assertThat(service.rank(chunk("plain.txt"))).isEqualTo(0.0);
    }

    private static PxChunk methodChunk(String content, String leidenWeight) {
        return PxChunk.create(c -> {
            c.setId("Foo.bar");
            c.setContent(content);
            c.getMetadata().put("typescript_code_section", "method");
            if (leidenWeight != null) {
                c.getMetadata().put("leiden_weight", leidenWeight);
            }
        });
    }

    @Test
    void defaultConstructorMethodChunkWithoutLeidenWeightKeepsBaseRank() {
        TypeScriptRankingService service = new TypeScriptRankingService();
        String content = "abcdefghij";   // length 10

        // No leiden_weight ⇒ the modulator does not support the chunk ⇒ weight 0 ⇒ exactly 10 * L.
        assertThat(service.rank(methodChunk(content, null))).isEqualTo(10.0 * content.length());
    }

    @Test
    void defaultConstructorMethodChunkWithLeidenWeightGetsCappedBonus() {
        TypeScriptRankingService service = new TypeScriptRankingService();
        String content = "abcdefghij";   // length 10

        // wBase=1.0 * 10 * 10 + min(bGraph=5.0 * 1.0, cap=5.0) = 100 + 5.
        assertThat(service.rank(methodChunk(content, "1.0"))).isEqualTo(10.0 * content.length() + 5.0);
    }
}
