package de.spraener.prjxp.chuno.docs.poi;

import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link Doc2HtmlConversionAgent}.
 *
 * Der erfolgreiche Pfad (Tika-Parser + HTML-Datei-Schreib) wird bereits von
 * {@code DocConversionRouterIntgrationTests#runConversionWord2Html} abgedeckt.
 * Hier werden die Schätz-Methoden und der Fehlerpfad getestet.
 */
class Doc2HtmlConversionAgentTest {

    @TempDir
    File tempDir;

    private Doc2HtmlConversionAgent uut;

    @BeforeEach
    void setUp() {
        uut = new Doc2HtmlConversionAgent();
    }

    @Test
    void sourceFormatIsWordDoc() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.WORD_DOC);
    }

    @Test
    void targetFormatIsHtml() {
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.HTML);
    }

    @Test
    void estimateCostsIsSimple() {
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(new File("x.doc"));
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.SIMPLE);
    }

    @Test
    void estimateQuantityIsOne() {
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(new File("x.doc"));
        assertThat(uut.estimateQuantity(artifakt)).isEqualTo(1);
    }

    @Test
    void convertThrowsRuntimeExceptionForCorruptOle2File() throws Exception {
        // OLE2-Magic-Bytes (D0 CF 11 E0 A1 B1 1A E1) + Nullen:
        // Tika detektiert OLE2/MS-Word, der Parser scheitert an der
        // ungültigen OLE-Struktur -> Exception -> RuntimeException
        File fake = new File(tempDir, "fake.doc");
        byte[] corrupt = new byte[520];
        corrupt[0] = (byte) 0xD0;
        corrupt[1] = (byte) 0xCF;
        corrupt[2] = 0x11;
        corrupt[3] = (byte) 0xE0;
        corrupt[4] = (byte) 0xA1;
        corrupt[5] = (byte) 0xB1;
        corrupt[6] = 0x1A;
        corrupt[7] = (byte) 0xE1;
        Files.write(fake.toPath(), corrupt);
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(fake);

        assertThatThrownBy(() -> uut.convert(root))
                .isInstanceOf(RuntimeException.class);

        // Es darf kein HTML-Child und keine HTML-Datei entstehen
        assertThat(root.getChilds()).isNull();
        assertThat(new File(fake.getAbsolutePath() + ".html")).doesNotExist();
    }
}
