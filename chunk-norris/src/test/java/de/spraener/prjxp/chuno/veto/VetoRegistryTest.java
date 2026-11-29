package de.spraener.prjxp.chuno.veto;

import de.spraener.prjxp.common.annotations.ChunkVeto;
import de.spraener.prjxp.common.config.ProjectDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ListableBeanFactory;

import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class VetoRegistryTest {

    private VetoRegistry registry;
    private VetoContext vetoContext;

    @BeforeEach
    void setUp() {
        vetoContext = mock(VetoContext.class);
        registry = new VetoRegistry(mock(ListableBeanFactory.class), vetoContext);
    }

    @Test
    void shouldVetoWithDefinitionSetsAndClearsContext() {
        ProjectDefinition def = mock(ProjectDefinition.class);
        Path path = Path.of("src/Test.vb");

        registry.shouldVeto(path, def);

        verify(vetoContext).set(def);
        verify(vetoContext).clear();
    }

    @Test
    void shouldVetoWithoutDefinitionDoesNotTouchContext() {
        Path path = Path.of("src/Test.vb");

        registry.shouldVeto(path);

        verifyNoInteractions(vetoContext);
    }

    @Test
    void shouldVetoWithDefinitionReturnsFalseWhenNoVetosRegistered() {
        ProjectDefinition def = mock(ProjectDefinition.class);
        Path path = Path.of("src/Test.vb");

        boolean result = registry.shouldVeto(path, def);

        assertThat(result).isFalse();
    }

    @Test
    void registeredVetoReturningTrueVetoesThePath() {
        registry.postProcessAfterInitialization(new AlwaysVetoes(), "alwaysVetoes");

        assertThat(registry.shouldVeto(Path.of("src/Test.vb"))).isTrue();
    }

    @Test
    void throwingVetoMethodIsSwallowedAndCountsAsNoVeto() {
        registry.postProcessAfterInitialization(new AlwaysThrows(), "alwaysThrows");

        assertThat(registry.shouldVeto(Path.of("src/Test.vb"))).isFalse();
    }

    @Test
    void nonBooleanOrWrongArityMethodsAreNotRegistered() {
        registry.postProcessAfterInitialization(new NotAVeto(), "notAVeto");

        assertThat(registry.shouldVeto(Path.of("src/Test.vb"))).isFalse();
    }

    // ------------------------------------------------------------------ fixtures

    public static class AlwaysVetoes {
        @ChunkVeto
        public boolean vetoEverything(Path p) {
            return true;
        }
    }

    public static class AlwaysThrows {
        @ChunkVeto
        public boolean broken(Path p) {
            throw new IllegalStateException("veto boom");
        }
    }

    public static class NotAVeto {
        @ChunkVeto
        public String notBoolean(Path p) {
            return "nope";
        }

        @ChunkVeto
        public boolean wrongArity(Path p, Path q) {
            return true;
        }
    }
}
