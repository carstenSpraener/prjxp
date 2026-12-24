package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.WeightedEdge;
import de.spraener.prjxp.common.util.LongOpenHashSet;
import nl.cwts.networkanalysis.Clustering;
import nl.cwts.networkanalysis.LeidenAlgorithm;
import nl.cwts.networkanalysis.Network;
import nl.cwts.util.LargeDoubleArray;
import nl.cwts.util.LargeIntArray;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * v2 default {@link GraphWeighter} (Phase 02: Graph-Bau).
 *
 * <ul>
 *   <li><b>weight</b> = normalized degree centrality ({@link DegreeCentrality}) —
 *       <i>never</i> community cohesion. Central (high-degree) nodes score high,
 *       peripheral nodes low.</li>
 *   <li><b>clusterId</b> = Leiden community over the undirected edge set, labelled
 *       {@code c0}, {@code c1}, … after {@code orderClustersByNNodes()}. Leiden only
 *       supplies the cluster ids; it does not influence the weight.</li>
 * </ul>
 *
 * <p>Deterministic: fixed seed {@code 42}, randomness {@code 0.0}, 10 iterations.
 * The undirected edge set aggregates {@code A→B} and {@code B→A} into one weighted pair
 * (duplicates sum); a self-loop counts once. Edges whose source or target is not a known
 * node id (external) are excluded from the network.
 *
 * <p><b>Resolution calibration (Phase 05 E2E):</b> CWTS optimizes the Constant Potts Model,
 * where the resolution is the minimum internal edge density a community must exceed. Code
 * graphs are sparse, so a fixed resolution of {@code 1.0} required a density above 100 %
 * and degenerated to one cluster per node (5 525 clusters for 5 541 nodes on the prjxp
 * graph). The resolution is therefore derived from the graph size:
 * {@code γ = 2 / sqrt(n)}, i.e. "target communities of about sqrt(n) nodes" (a tree-like
 * community of size {@code s} has ~{@code s} edges and {@code s(s-1)/2} pairs, hence a
 * density of ~{@code 2/s}). On the prjxp graph that yields ~395 multi-node communities
 * (top cluster 91 nodes, ~90 % module purity); isolated nodes stay singletons.
 */
@Component
@Primary
public class LeidenWeighter implements GraphWeighter {

    private static final int N_ITERATIONS = 10;
    private static final double RANDOMNESS = 0.0;
    private static final long SEED = 42L;

    @Override
    public CodeGraph apply(CodeGraph graph) {
        if (graph.nodes().isEmpty()) {
            return graph;
        }

        Map<String, Double> weights = DegreeCentrality.weights(graph);
        Map<String, String> clusters = leidenClusters(graph);

        List<GraphNode> rated = graph.nodes().stream()
                .map(n -> n.withRating(clusters.get(n.id()), weights.getOrDefault(n.id(), 0.0)))
                .toList();
        return new CodeGraph(rated, graph.edges());
    }

    /**
     * Clusters an explicit weighted undirected graph. The supplied gamma is used directly;
     * the code-graph resolution heuristic remains unchanged.
     */
    public Map<String, String> clusterWeighted(
            List<String> nodeIds, List<WeightedEdge> weightedEdges, double gamma) {
        Map<String, Integer> index = new LinkedHashMap<>();
        for (String id : nodeIds) {
            index.putIfAbsent(id, index.size());
        }

        int nodeCount = index.size();
        Map<String, String> clusterOf = new LinkedHashMap<>();
        if (nodeCount == 0) {
            return clusterOf;
        }

        Map<Long, Integer> pairs = new LinkedHashMap<>();
        List<int[]> endpoints = new ArrayList<>();
        List<Double> weights = new ArrayList<>();
        for (WeightedEdge edge : weightedEdges) {
            Integer first = index.get(edge.source());
            Integer second = index.get(edge.target());
            if (first == null || second == null || first.equals(second)) {
                continue;
            }
            int low = Math.min(first, second);
            int high = Math.max(first, second);
            long key = ((long) low << 32) | (high & 0xffffffffL);
            Integer existing = pairs.get(key);
            if (existing == null) {
                pairs.put(key, endpoints.size());
                endpoints.add(new int[]{low, high});
                weights.add(edge.weight());
            } else {
                weights.set(existing, weights.get(existing) + edge.weight());
            }
        }

        int[] sources = new int[endpoints.size()];
        int[] targets = new int[endpoints.size()];
        double[] strengths = new double[endpoints.size()];
        for (int i = 0; i < endpoints.size(); i++) {
            sources[i] = endpoints.get(i)[0];
            targets[i] = endpoints.get(i)[1];
            strengths[i] = weights.get(i);
        }

        int[] clusters = clusterWeighted(nodeCount, sources, targets, strengths, gamma);
        for (Map.Entry<String, Integer> entry : index.entrySet()) {
            clusterOf.put(entry.getKey(), "s" + clusters[entry.getValue()]);
        }
        return clusterOf;
    }

    /** True when any unordered pair appears more than once (rare: the batch hands in unique edges). */
    private static boolean hasDuplicatePairs(int[] sources, int[] targets) {
        LongOpenHashSet seen = new LongOpenHashSet(Math.max(16, sources.length));
        for (int edge = 0; edge < sources.length; edge++) {
            if (sources[edge] == targets[edge]) {
                continue;
            }
            if (!seen.add(pairKey(sources[edge], targets[edge]))) {
                return true;
            }
        }
        return false;
    }

    private static long pairKey(int first, int second) {
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        return ((long) low << 32) | (high & 0xffffffffL);
    }

    /**
     * Clusters a graph whose nodes are dense indices and whose edges are primitive arrays.
     * <p>
     * Same algorithm, same seed, same iteration count as the id-based overload — the result is
     * identical, it just avoids the {@code Map<String,Integer>} index, the {@code WeightedEdge}
     * records and the {@code double[]} aggregation entries. That is what lets the enrichment
     * batch cluster a project with millions of chunks.
     *
     * @param nodeCount number of nodes; every endpoint must be {@code < nodeCount}
     * @return cluster label per node index
     */
    public int[] clusterWeighted(int nodeCount, int[] sources, int[] targets,
                                 double[] strengths, double gamma) {
        if (nodeCount <= 0) {
            return new int[0];
        }
        int edgeCount = sources.length;
        boolean noEdges = true;
        for (int edge = 0; edge < edgeCount; edge++) {
            if (sources[edge] != targets[edge]) {
                noEdges = false;
                break;
            }
        }
        if (noEdges) {
            int[] isolated = new int[nodeCount];
            for (int node = 0; node < nodeCount; node++) {
                isolated[node] = node;
            }
            return isolated;
        }

        int[] uniqueSources = sources;
        int[] uniqueTargets = targets;
        double[] uniqueWeights = strengths;
        if (hasDuplicatePairs(sources, targets)) {
            // CWTS rejects repeated endpoints; the id-based overload summed their weights.
            java.util.LinkedHashMap<Long, Integer> slotByPair = new java.util.LinkedHashMap<>();
            java.util.List<Integer> slotSources = new ArrayList<>();
            java.util.List<Integer> slotTargets = new ArrayList<>();
            java.util.List<Double> slotWeights = new ArrayList<>();
            for (int edge = 0; edge < edgeCount; edge++) {
                long key = pairKey(sources[edge], targets[edge]);
                Integer slot = slotByPair.get(key);
                if (slot == null) {
                    slotByPair.put(key, slotSources.size());
                    slotSources.add(sources[edge]);
                    slotTargets.add(targets[edge]);
                    slotWeights.add(strengths[edge]);
                } else {
                    slotWeights.set(slot, slotWeights.get(slot) + strengths[edge]);
                }
            }
            uniqueSources = new int[slotSources.size()];
            uniqueTargets = new int[slotTargets.size()];
            uniqueWeights = new double[slotWeights.size()];
            for (int slot = 0; slot < uniqueSources.length; slot++) {
                uniqueSources[slot] = slotSources.get(slot);
                uniqueTargets[slot] = slotTargets.get(slot);
                uniqueWeights[slot] = slotWeights.get(slot);
            }
        }

        int uniqueCount = uniqueSources.length;
        LargeIntArray[] edges = {new LargeIntArray(uniqueCount), new LargeIntArray(uniqueCount)};
        LargeDoubleArray edgeWeights = new LargeDoubleArray(uniqueCount);
        for (int edge = 0; edge < uniqueCount; edge++) {
            edges[0].set(edge, uniqueSources[edge]);
            edges[1].set(edge, uniqueTargets[edge]);
            edgeWeights.set(edge, uniqueWeights[edge]);
        }

        Network network = new Network(nodeCount, false, edges, edgeWeights, false, true);
        LeidenAlgorithm algorithm = new LeidenAlgorithm(
                gamma, N_ITERATIONS, RANDOMNESS, new Random(SEED));
        Clustering clustering = algorithm.findClustering(network);
        clustering.orderClustersByNNodes();
        int[] clusters = new int[nodeCount];
        for (int node = 0; node < nodeCount; node++) {
            clusters[node] = clustering.getCluster(node);
        }
        return clusters;
    }

    /** Maps every node id to its Leiden cluster id ({@code c0}, {@code c1}, …). */
    private Map<String, String> leidenClusters(CodeGraph graph) {
        // Node ids to dense integer indices in node order (first occurrence wins for duplicates).
        // The index must stay dense: Network requires every edge endpoint < nNodes.
        Map<String, Integer> index = new HashMap<>();
        List<GraphNode> nodes = graph.nodes();
        for (GraphNode node : nodes) {
            index.putIfAbsent(node.id(), index.size());
        }
        int n = index.size();

        Map<String, String> clusterOf = new HashMap<>();
        if (n == 1) {
            clusterOf.put(nodes.get(0).id(), "c0");
            return clusterOf;
        }

        // Aggregate the undirected edge set: A→B and B→A collapse into one weighted
        // pair, duplicates sum, a self-loop counts once.
        Map<Long, double[]> aggregated = new HashMap<>(); // key -> {lo, hi, weight}
        for (GraphEdge e : graph.edges()) {
            if (e.type().isStructural()) {
                continue; // navigation edges must not shape the communities
            }
            Integer a = index.get(e.source());
            Integer b = index.get(e.target());
            if (a == null || b == null) {
                continue; // external endpoint — not part of the network
            }
            int lo = Math.min(a, b);
            int hi = Math.max(a, b);
            long key = ((long) lo << 32) | hi;
            double[] entry = aggregated.get(key);
            if (entry == null) {
                aggregated.put(key, new double[]{lo, hi, 1.0});
            } else {
                entry[2] += 1.0;
            }
        }

        if (aggregated.isEmpty()) {
            // No internal edges: every node is its own cluster.
            int c = 0;
            for (GraphNode node : nodes) {
                clusterOf.putIfAbsent(node.id(), "c" + c++);
            }
            return clusterOf;
        }

        int m = aggregated.size();
        LargeIntArray[] edges = {new LargeIntArray(m), new LargeIntArray(m)};
        LargeDoubleArray edgeWeights = new LargeDoubleArray(m);
        int i = 0;
        for (double[] entry : aggregated.values()) {
            edges[0].set(i, (int) entry[0]);
            edges[1].set(i, (int) entry[1]);
            edgeWeights.set(i, entry[2]);
            i++;
        }

        Network network = new Network(n, false, edges, edgeWeights, false, true);
        LeidenAlgorithm algorithm = new LeidenAlgorithm(resolutionFor(n), N_ITERATIONS, RANDOMNESS, new Random(SEED));
        Clustering clustering = algorithm.findClustering(network);
        clustering.orderClustersByNNodes();

        for (Map.Entry<String, Integer> e : index.entrySet()) {
            clusterOf.put(e.getKey(), "c" + clustering.getCluster(e.getValue()));
        }
        return clusterOf;
    }

    /**
     * CPM resolution for a graph with {@code n} nodes: {@code 2 / sqrt(n)}.
     *
     * <p>A tree-like community of size {@code s} has ~{@code s} internal edges and
     * {@code s(s-1)/2} node pairs, i.e. an internal density of about {@code 2/s}. Targeting
     * communities of ~{@code sqrt(n)} nodes therefore means requiring a density of
     * {@code 2/sqrt(n)}. This keeps the ids meaningful across graph sizes — a fixed
     * resolution cannot serve both a 6-node unit-test graph and a 5 500-node project graph
     * (see the class Javadoc).
     */
    private static double resolutionFor(int n) {
        return 2.0 / Math.sqrt(n);
    }
}
