package de.spraener.prjxp.chuno.docs.txt;

import de.spraener.prjxp.common.errorlog.PxLogService;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.scripting.ScriptCompileService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class TextChunkerTest {
    PxLogService logServiceMock = mock(PxLogService.class);

    @Test
    void chunkGoFK_TextFile() throws Exception {
        URL resource = getClass().getClassLoader().getResource("test-go-fk.txt");
        if (resource != null) {
            String fqFileName = new File(resource.toURI()).getAbsolutePath();
            TextChunker uut = new TextChunker(logServiceMock, new ScriptCompileService());
            uut.chunkTextFile(new File(fqFileName)).forEach(
                    c -> System.out.printf("Chunk %s [%d of %d]: Länge: %d, Zeilen %s-%s.%n",
                            c.getId(),
                            c.getPart(),
                            c.getTotal(),
                            c.getContent().length(),
                            c.getFromLine(),
                            c.getToLine()
                    )
            );
        }
    }

    @Test
    void txtWithoutGroovySiblingUsesTheDefaultLineConsumer(@TempDir Path dir) throws Exception {
        // no .groovy sibling -> the (empty) default line consumer is used for every line
        Path txt = dir.resolve("plain.txt");
        Files.writeString(txt, "line one\nline two\nline three\n");

        TextChunker uut = new TextChunker(logServiceMock, new ScriptCompileService());
        List<PxChunk> chunks = uut.chunkTextFile(txt.toFile()).toList();

        // single section, no id change -> nothing is flushed at EOF
        assertThat(chunks).isEmpty();
    }

    @Test
    void groovyScriptExceptionIsLoggedNotRethrown(@TempDir Path dir) throws Exception {
        Path txt = dir.resolve("boom.txt");
        Files.writeString(txt, "alpha\nbeta\n");
        Files.writeString(dir.resolve("boom.groovy"), "throw new IllegalStateException('script boom')\n");

        TextChunker uut = new TextChunker(logServiceMock, new ScriptCompileService());
        assertThatCode(() -> uut.chunkTextFile(txt.toFile()).toList())
                .doesNotThrowAnyException();

        verify(logServiceMock, atLeastOnce()).error(any(Throwable.class), anyString(), any(), any());
    }

    @Test
    void unreadableFileIsWrappedInRuntimeException() {
        TextChunker uut = new TextChunker(logServiceMock, new ScriptCompileService());

        assertThatThrownBy(() -> uut.chunkTextFile(new File("/does/not/exist-12345.txt")))
                .isInstanceOf(RuntimeException.class);
    }

    @Test
    void chunkSpaceInvadersFK_TextFile() throws Exception {
        URL resource = getClass().getClassLoader().getResource("test-spaceinvaders-fk.txt");
        if (resource != null) {
            String fqFileName = new File(resource.toURI()).getAbsolutePath();
            TextChunker uut = new TextChunker(logServiceMock, new ScriptCompileService());
            uut.chunkTextFile(new File(fqFileName)).forEach(
                    c -> System.out.printf("Chunk %s [%d of %d]: Länge: %d, Zeilen %s-%s.%n",
                            c.getId(),
                            c.getPart(),
                            c.getTotal(),
                            c.getContent().length(),
                            c.getFromLine(),
                            c.getToLine()
                    )
            );
        }
    }

}