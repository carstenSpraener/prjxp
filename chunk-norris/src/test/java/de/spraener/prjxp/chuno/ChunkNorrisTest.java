package de.spraener.prjxp.chuno;

import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.NoSuchElementException;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Covers the {@code chunoRun} CommandLineRunner bean of {@link ChunkNorris}.
 * The {@code main} method (Spring Boot entry point) is deliberately not tested:
 * it would boot the entire application and is covered by the end-to-end plugin tests.
 */
class ChunkNorrisTest {
    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream capturedOut;

    @BeforeEach
    void captureConsole() {
        capturedOut = new ByteArrayOutputStream();
        System.setOut(new PrintStream(capturedOut, true));
    }

    @AfterEach
    void restoreConsole() {
        System.setOut(originalOut);
    }

    @Test
    void runBeanPrintsActiveProjectAndExecutesThePipeline() throws Exception {
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("my-project");
        PrjXPConfig cfg = Mockito.mock(PrjXPConfig.class);
        Mockito.when(cfg.getActiveProject()).thenReturn(Optional.of(pd));
        ChunkProcess chunkProcess = Mockito.mock(ChunkProcess.class);

        new ChunkNorris().run(cfg, chunkProcess).run();

        assertThat(capturedOut.toString()).contains("Running on Project: my-project");
        Mockito.verify(chunkProcess).execute();
    }

    @Test
    void runBeanWithoutActiveProjectThrowsBeforeExecuting() throws Exception {
        PrjXPConfig cfg = Mockito.mock(PrjXPConfig.class);
        Mockito.when(cfg.getActiveProject()).thenReturn(Optional.empty());
        ChunkProcess chunkProcess = Mockito.mock(ChunkProcess.class);

        assertThatThrownBy(() -> new ChunkNorris().run(cfg, chunkProcess).run())
                .isInstanceOf(NoSuchElementException.class);
        Mockito.verify(chunkProcess, Mockito.never()).execute();
    }
}
