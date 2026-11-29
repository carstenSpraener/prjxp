package de.spraener.prjxp.chuno.code.java;

import de.spraener.prjxp.chuno.util.DependencyRegistry;
import de.spraener.prjxp.chuno.util.DependencyRegistryManager;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.File;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link JavaDependenciesChunker} (no Spring context): the
 * {@link DependencyRegistryManager} is built manually with a mocked
 * {@link Environment} so the default {@code de.spraener} prefix applies.
 */
class JavaDependenciesChunkerTest {

    private DependencyRegistryManager depRegMgr;
    private JavaDependenciesChunker uut;

    @BeforeEach
    void setUp() {
        Environment env = mock(Environment.class);
        when(env.getProperty(anyString(), anyString())).thenReturn("de.spraener");
        depRegMgr = new DependencyRegistryManager(env);
        uut = new JavaDependenciesChunker(depRegMgr);
        ReflectionTestUtils.setField(uut, "chunkSize", 600);
        ReflectionTestUtils.setField(uut, "overlap", 50);
    }

    @Test
    void matchesAlwaysFalse() {
        assertThat(uut.matches(new File("anything.java"))).isFalse();
    }

    @Test
    void chunkCreatesDependencyChunkPerSource() {
        DependencyRegistry reg = depRegMgr.get(JavaDependencyHandler.JAVA_DEPENDENCIES);
        reg.addDependency("de.spraener.foo.Bar", "de.spraener.baz.Qux");
        reg.addDependency("de.spraener.foo.Bar", "de.spraener.baz.Other");
        reg.addDependency("de.spraener.foo.Bar", "com.example.External"); // outside prefix → ignored
        reg.addDependency("de.spraener.baz.Qux", "de.spraener.foo.Bar");

        List<PxChunk> chunks = uut.chunk(new File("de/spraener/foo/Bar.java")).toList();

        // one chunk per source that has outgoing dependencies (Bar and Qux)
        assertThat(chunks).hasSize(2);

        PxChunk barChunk = chunks.stream()
                .filter(c -> c.getId().equals("de.spraener.foo.Bar.dependencies"))
                .findFirst().orElseThrow();
        assertThat(barChunk.getMimeType()).isEqualTo("text/plain");
        assertThat(barChunk.getParent()).isEqualTo("de.spraener.foo.Bar");
        assertThat(barChunk.getMetadata().get("java_code_section")).isEqualTo("dependenciesInfo");
        assertThat(barChunk.getContent())
                .contains("## Dependencies of de.spraener.foo.Bar:")
                .contains("**Outgoing**")
                .contains("de.spraener.baz.Qux")
                .contains("de.spraener.baz.Other")
                .doesNotContain("com.example.External")
                .contains("**Incoming**");

        PxChunk quxChunk = chunks.stream()
                .filter(c -> c.getId().equals("de.spraener.baz.Qux.dependencies"))
                .findFirst().orElseThrow();
        assertThat(quxChunk.getContent())
                .contains("de.spraener.foo.Bar"); // Bar depends on Qux → incoming for Qux
    }

    @Test
    void chunkWithoutRegisteredDependenciesIsEmpty() {
        assertThat(uut.chunk(new File("de/spraener/foo/Bar.java")).toList()).isEmpty();
    }
}
