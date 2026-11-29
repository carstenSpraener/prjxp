package de.spraener.prjxp.chuno.docs;

import de.spraener.prjxp.common.errorlog.PxLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Tests for {@link MetaInfReader}.
 *
 * Alle Sidecar-Dateien (.meta) werden zur Laufzeit in {@code @TempDir}
 * erzeugt — kein Netzwerk, keine statischen Fixtures.
 */
class MetaInfReaderTest {

    @TempDir
    File tempDir;

    private PxLogService logService;
    private MetaInfReader uut;

    @BeforeEach
    void setUp() {
        logService = mock(PxLogService.class);
        uut = new MetaInfReader(logService);
    }

    private File createOriginal(String name) throws IOException {
        File f = new File(tempDir, name);
        Files.writeString(f.toPath(), "original content");
        return f;
    }

    @Test
    void returnsEmptyMapWhenSidecarIsMissing() throws IOException {
        File original = createOriginal("doc.pdf");

        Map<String, String> result = uut.readMetaInf(original);

        assertThat(result).isEmpty();
        verifyNoInteractions(logService);
    }

    @Test
    void readsValidJsonSidecar() throws IOException {
        File original = createOriginal("doc.pdf");
        Files.writeString(new File(tempDir, "doc.pdf.meta").toPath(),
                "{\"author\":\"Max Mustermann\",\"pages\":\"42\"}");

        Map<String, String> result = uut.readMetaInf(original);

        assertThat(result)
                .containsEntry("author", "Max Mustermann")
                .containsEntry("pages", "42");
        verifyNoInteractions(logService);
    }

    @Test
    void returnsEmptyMapAndLogsErrorForInvalidJson() throws IOException {
        File original = createOriginal("doc.pdf");
        Files.writeString(new File(tempDir, "doc.pdf.meta").toPath(), "definitely not json {");

        Map<String, String> result = uut.readMetaInf(original);

        assertThat(result).isEmpty();
        verify(logService).error(any(Throwable.class), anyString(), any(Object[].class));
    }

    @Test
    void returnsEmptyMapForEmptySidecarFile() throws IOException {
        File original = createOriginal("doc.pdf");
        Files.writeString(new File(tempDir, "doc.pdf.meta").toPath(), "");

        Map<String, String> result = uut.readMetaInf(original);

        assertThat(result).isEmpty();
        verify(logService).error(any(Throwable.class), anyString(), any(Object[].class));
    }
}
