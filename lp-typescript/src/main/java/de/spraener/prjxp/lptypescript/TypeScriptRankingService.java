package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.config.GraphRerankConfig;
import de.spraener.prjxp.common.model.PxChunk;

import java.util.List;

/**
 * Plugin-local TS copy of the golden-retriever {@code ChunkRankingService}
 * (no Spring, no {@code @Service}).
 *
 * <p>A plugin cannot receive Spring-managed configuration, so the default
 * constructor uses the {@link GraphRerankConfig} defaults
 * ({@code floor=0.8, bGraph=5.0, cap=5.0, wBase=1.0}); the host's
 * {@code prjxp.graph.rerank.*} properties are not visible to the plugin.
 *
 * <p>No modulator in this phase: TypeScript chunks carry no code graph
 * (no {@code leiden_weight}), so a modulator would be dead code.
 */
public class TypeScriptRankingService {
    private final List<ChunkRankingStrategy> strategies;
    private final GraphRerankConfig graphRerankConfig;

    public TypeScriptRankingService(List<ChunkRankingStrategy> strategies, GraphRerankConfig graphRerankConfig) {
        this.strategies = strategies;
        this.graphRerankConfig = graphRerankConfig;
    }

    /**
     * Default: the TS ranker (base) + default graph-rerank weights.
     * No modulator: TypeScript has no code graph, so the rank is exactly
     * {@code wBase * baseRank}.
     */
    public TypeScriptRankingService() {
        this(List.of(new TypeScriptChunkRanker()), new GraphRerankConfig());
    }

    /**
     * {@code wBase*baseRank + min(bGraph*weight, cap)}.
     * No modulators → {@code weight} is 0 → exactly the old base rank.
     */
    public double rank(PxChunk chunk) {
        Double base = null;
        Double weight = null;
        for (ChunkRankingStrategy strategy : strategies) {
            if (!strategy.supports(chunk)) continue;
            if (strategy.isModulator()) {
                if (weight == null) weight = strategy.rank(chunk);
            } else if (base == null) {
                base = strategy.rank(chunk);
            }
        }
        double b = base != null ? base : 0.0;
        double w = weight != null ? weight : 0.0;
        return graphRerankConfig.getWBase() * b + Math.min(graphRerankConfig.getBGraph() * w, graphRerankConfig.getCap());
    }
}
