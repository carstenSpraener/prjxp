package de.spraener.prjxp.chuno.util;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class DependencyRegistryTest {

    private final DependencyRegistry uut = new DependencyRegistry("test", "java:");

    @Test
    void addDependencyTracksBothDirections() {
        uut.addDependency("java:A", "java:B");

        assertThat(uut.getDependencies("java:A")).containsExactly("java:B");
        assertThat(uut.getUsedBy("java:B")).containsExactly("java:A");
        assertThat(uut.keyStream()).containsExactly("java:A");
    }

    @Test
    void targetsOutsideThePrefixAreIgnored() {
        uut.addDependency("java:A", "cs:B");

        assertThat(uut.getDependencies("java:A")).isEmpty();
        assertThat(uut.getUsedBy("cs:B")).isEmpty();
        assertThat(uut.keyStream()).isEmpty();
    }

    @Test
    void unknownKeysYieldEmptyViews() {
        assertThat(uut.getDependencies("java:Nope")).isEmpty();
        assertThat(uut.getUsedBy("java:Nope")).isEmpty();
    }

    @Test
    void clearRemsAllDependenciesButKeepsUsedBy() {
        uut.addDependency("java:A", "java:B");
        uut.addDependency("java:C", "java:B");

        uut.clear();

        assertThat(uut.getDependencies("java:A")).isEmpty();
        assertThat(uut.keyStream()).isEmpty();
        // clear() only resets the dependency direction; usedBy is not touched
        assertThat(uut.getUsedBy("java:B")).containsExactlyInAnyOrder("java:A", "java:C");
    }
}
