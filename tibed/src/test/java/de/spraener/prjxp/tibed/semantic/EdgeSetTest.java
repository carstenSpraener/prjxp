package de.spraener.prjxp.tibed.semantic;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class EdgeSetTest {

    @Test
    void collapsesUnorderedPairsAndKeepsTheFirstStrength() {
        EdgeSet edges = new EdgeSet();

        assertThat(edges.add(3, 7, 0.9)).isTrue();
        assertThat(edges.add(7, 3, 0.4)).isFalse();

        assertThat(edges.size()).isEqualTo(1);
        assertThat(edges.source(0)).isEqualTo(3);
        assertThat(edges.target(0)).isEqualTo(7);
        assertThat(edges.strength(0)).isEqualTo(0.9);
    }

    @Test
    void ignoresSelfLoopsAndNegativeEndpoints() {
        EdgeSet edges = new EdgeSet();

        assertThat(edges.add(2, 2, 1.0)).isFalse();
        assertThat(edges.add(-1, 2, 1.0)).isFalse();
        assertThat(edges.size()).isZero();
    }

    @Test
    void growsBeyondTheInitialCapacity() {
        EdgeSet edges = new EdgeSet();
        for (int i = 0; i < 500; i++) {
            edges.add(i, i + 1, 0.5);
        }

        assertThat(edges.size()).isEqualTo(500);
        assertThat(edges.sources()).hasSize(500);
        assertThat(edges.strengths()).containsOnly(0.5);
    }

    @Test
    void csrListsEveryNeighbourOnce() {
        EdgeSet edges = new EdgeSet();
        edges.add(0, 1, 1.0);
        edges.add(0, 2, 1.0);
        edges.add(1, 2, 1.0);

        EdgeSet.Csr csr = edges.toCsr(3);

        assertThat(csr.degree(0)).isEqualTo(2);
        assertThat(new int[]{csr.neighbour(0, 0), csr.neighbour(0, 1)}).containsExactlyInAnyOrder(1, 2);
        assertThat(csr.degree(1)).isEqualTo(2);
        assertThat(new int[]{csr.neighbour(1, 0), csr.neighbour(1, 1)}).containsExactlyInAnyOrder(0, 2);
        assertThat(csr.degree(2)).isEqualTo(2);
    }

    @Test
    void csrKeepsEdgeOrderWithinARow() {
        EdgeSet edges = new EdgeSet();
        edges.add(0, 2, 1.0);
        edges.add(0, 1, 1.0);

        EdgeSet.Csr csr = edges.toCsr(3);

        assertThat(csr.neighbour(0, 0)).isEqualTo(2);
        assertThat(csr.neighbour(0, 1)).isEqualTo(1);
    }

    @Test
    void isolatedNodesHaveDegreeZero() {
        EdgeSet edges = new EdgeSet();
        edges.add(0, 1, 1.0);

        EdgeSet.Csr csr = edges.toCsr(4);

        assertThat(csr.degree(2)).isZero();
        assertThat(csr.degree(3)).isZero();
    }
}
