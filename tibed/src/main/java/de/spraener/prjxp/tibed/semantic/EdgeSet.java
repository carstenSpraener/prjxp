package de.spraener.prjxp.tibed.semantic;

import de.spraener.prjxp.common.util.LongOpenHashSet;

/**
 * The edges of one semantic graph in primitive, growing arrays. Endpoints are dense node
 * indices (see {@link SemanticNodes}).
 * <p>
 * The batch used to collect {@code SemanticEdge} records (two strings each) and then copy them
 * into {@code WeightedEdge} records for the clusterer. At twenty edges per node that is the
 * second largest allocation of the phase, and every byte of it is redundant: the clusterer only
 * needs {@code (int, int, float)}.
 * <p>
 * Duplicate unordered pairs collapse, first occurrence wins — the same rule the string-keyed
 * map applied before, so the edge set stays identical.
 */
public final class EdgeSet {

    private int[] source = new int[64];
    private int[] target = new int[64];
    private double[] strength = new double[64];
    private int size;
    private final LongOpenHashSet pairs = new LongOpenHashSet();

    /** Adds an undirected edge. @return false when the pair was already present */
    public boolean add(int first, int second, double weight) {
        if (first < 0 || second < 0 || first == second) {
            return false;
        }
        int low = Math.min(first, second);
        int high = Math.max(first, second);
        long key = ((long) low << 32) | (high & 0xffffffffL);
        if (!pairs.add(key)) {
            return false;
        }
        if (size == source.length) {
            grow();
        }
        source[size] = low;
        target[size] = high;
        strength[size] = weight;
        size++;
        return true;
    }

    public int size() {
        return size;
    }

    public int source(int edge) {
        return source[edge];
    }

    public int target(int edge) {
        return target[edge];
    }

    public double strength(int edge) {
        return strength[edge];
    }

    /** Used range of the source array (no copy). */
    public int[] sources() {
        return java.util.Arrays.copyOf(source, size);
    }

    public int[] targets() {
        return java.util.Arrays.copyOf(target, size);
    }

    public double[] strengths() {
        return java.util.Arrays.copyOf(strength, size);
    }

    /**
     * Undirected adjacency as compressed sparse rows over {@code nodeCount} nodes: the
     * neighbours of node {@code i} are {@code neighbours[start[i] .. start[i+1])}.
     */
    public Csr toCsr(int nodeCount) {
        int[] start = new int[nodeCount + 1];
        for (int edge = 0; edge < size; edge++) {
            start[source[edge] + 1]++;
            start[target[edge] + 1]++;
        }
        for (int i = 0; i < nodeCount; i++) {
            start[i + 1] += start[i];
        }
        int[] neighbours = new int[size * 2];
        int[] cursor = java.util.Arrays.copyOf(start, nodeCount);
        for (int edge = 0; edge < size; edge++) {
            neighbours[cursor[source[edge]]++] = target[edge];
            neighbours[cursor[target[edge]]++] = source[edge];
        }
        return new Csr(start, neighbours);
    }

    /** Compressed sparse row adjacency. */
    public record Csr(int[] start, int[] neighbours) {
        public int degree(int node) {
            return start[node + 1] - start[node];
        }

        public int neighbour(int node, int offset) {
            return neighbours[start[node] + offset];
        }
    }

    private void grow() {
        int capacity = source.length << 1;
        source = java.util.Arrays.copyOf(source, capacity);
        target = java.util.Arrays.copyOf(target, capacity);
        strength = java.util.Arrays.copyOf(strength, capacity);
    }
}
