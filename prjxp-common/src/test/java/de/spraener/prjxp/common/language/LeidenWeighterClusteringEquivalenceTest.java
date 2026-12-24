package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.WeightedEdge;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The streaming rewrite replaced the string-keyed clustering with a primitive one. Both must
 * produce the same clusters for the same graph — the enrichment result depends on it.
 */
class LeidenWeighterClusteringEquivalenceTest {

    private final LeidenWeighter weighter = new LeidenWeighter();

    @Test
    void intOverloadMatchesIdOverloadOnARandomGraph() {
        List<String> nodeIds = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            nodeIds.add("node-" + i);
        }
        List<WeightedEdge> edges = randomEdges(nodeIds, 400, 42L);

        Map<String, String> byId = weighter.clusterWeighted(nodeIds, edges, 0.5);

        int[] sources = new int[edges.size()];
        int[] targets = new int[edges.size()];
        double[] strengths = new double[edges.size()];
        Map<String, Integer> index = new LinkedHashMap<>();
        for (String id : nodeIds) {
            index.putIfAbsent(id, index.size());
        }
        for (int edge = 0; edge < edges.size(); edge++) {
            sources[edge] = index.get(edges.get(edge).source());
            targets[edge] = index.get(edges.get(edge).target());
            strengths[edge] = edges.get(edge).weight();
        }
        int[] clusters = weighter.clusterWeighted(nodeIds.size(), sources, targets, strengths, 0.5);

        for (int node = 0; node < nodeIds.size(); node++) {
            assertThat("s" + clusters[node])
                    .as("cluster of %s", nodeIds.get(node))
                    .isEqualTo(byId.get(nodeIds.get(node)));
        }
    }

    @Test
    void graphWithoutEdgesYieldsOneSingletonClusterPerNode() {
        int[] clusters = weighter.clusterWeighted(4, new int[0], new int[0], new double[0], 1.0);

        assertThat(clusters).containsExactly(0, 1, 2, 3);
    }

    @Test
    void emptyGraphYieldsNoClusters() {
        assertThat(weighter.clusterWeighted(0, new int[0], new int[0], new double[0], 1.0))
                .isEmpty();
    }

    @Test
    void singleNodeYieldsClusterZero() {
        assertThat(weighter.clusterWeighted(1, new int[0], new int[0], new double[0], 1.0))
                .containsExactly(0);
    }

    @Test
    void duplicateEdgesAreSummedLikeTheIdOverload() {
        List<String> nodeIds = List.of("a", "b", "c");
        List<WeightedEdge> duplicated = List.of(
                new WeightedEdge("a", "b", 0.2),
                new WeightedEdge("b", "a", 0.3),
                new WeightedEdge("b", "c", 0.4));

        Map<String, String> byId = weighter.clusterWeighted(nodeIds, duplicated, 0.5);

        int[] clusters = weighter.clusterWeighted(3,
                new int[]{0, 0, 1}, new int[]{1, 1, 2}, new double[]{0.2, 0.3, 0.4}, 0.5);

        assertThat("s" + clusters[0]).isEqualTo(byId.get("a"));
        assertThat("s" + clusters[1]).isEqualTo(byId.get("b"));
        assertThat("s" + clusters[2]).isEqualTo(byId.get("c"));
    }

    private static List<WeightedEdge> randomEdges(List<String> nodeIds, int count, long seed) {
        Random random = new Random(seed);
        List<WeightedEdge> edges = new ArrayList<>(count);
        int emitted = 0;
        while (emitted < count) {
            int first = random.nextInt(nodeIds.size());
            int second = random.nextInt(nodeIds.size());
            if (first == second) {
                continue;
            }
            edges.add(new WeightedEdge(nodeIds.get(first), nodeIds.get(second),
                    0.5 + random.nextDouble() * 0.5));
            emitted++;
        }
        return edges;
    }
}
