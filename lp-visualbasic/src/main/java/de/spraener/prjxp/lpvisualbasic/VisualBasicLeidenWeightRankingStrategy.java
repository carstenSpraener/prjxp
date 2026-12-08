package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.graph.GraphRerank;
import de.spraener.prjxp.common.model.PxChunk;

/**
 * Plugin-local VB copy of the golden-retriever {@code LeidenWeightRankingStrategy}
 * (no Spring, no {@code @Service}).
 *
 * <p>A <em>modulator</em>: it contributes an additive graph bonus on top of the base rank
 * instead of being the base rank itself. It supports exactly the chunks the host stamped with
 * a {@code leiden_weight} (see {@link de.spraener.prjxp.common.graph.GraphMetadata}); the
 * {@link VisualBasicRankingService} combines it as
 * {@code wBase*base + min(bGraph*weight, cap)}.
 *
 * <p>Chunks without a {@code leiden_weight} are not supported, so they keep exactly the old
 * base rank (weight 0 ⇒ no bonus). The weight is the parsed {@code leiden_weight} value, or
 * {@code 0.0} when the value is blank or unparseable.
 */
public class VisualBasicLeidenWeightRankingStrategy implements ChunkRankingStrategy {

    @Override
    public boolean supports(PxChunk chunk) {
        return chunk != null
                && chunk.getMetadata() != null
                && chunk.getMetadata().containsKey(GraphRerank.MDKEY_LEIDEN_WEIGHT);
    }

    /** The Leiden weight, or {@code 0.0} when absent/blank/unparseable. */
    @Override
    public double rank(PxChunk chunk) {
        if (chunk == null || chunk.getMetadata() == null) {
            return 0.0;
        }
        String weight = chunk.getMetadata().get(GraphRerank.MDKEY_LEIDEN_WEIGHT);
        if (weight == null || weight.isBlank()) {
            return 0.0;
        }
        try {
            return Double.parseDouble(weight.trim());
        } catch (NumberFormatException e) {
            return 0.0;
        }
    }

    @Override
    public boolean isModulator() {
        return true;
    }
}
