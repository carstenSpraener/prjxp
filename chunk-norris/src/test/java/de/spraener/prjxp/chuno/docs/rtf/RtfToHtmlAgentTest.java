package de.spraener.prjxp.chuno.docs.rtf;

import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link RtfToHtmlAgent}.
 *
 * RTF ist ein Textformat, daher kann die Fixture als String zur Laufzeit
 * erzeugt werden (kein Netzwerk, keine Binär-Resource nötig).
 *
 * Hinweis: Die Produktion implementiert {@code convert()} so, dass das
 * erzeugte HTML-{@link DocArtifakt} NICHT als Child am Input angehängt wird
 * (kein {@code input.addChild(htmlArt)}). Das wird hier bewusst nicht
 * "korrigiert" (Produktionscode bleibt unverändert), sondern nur verifiziert,
 * dass die Konvertierung fehlerfrei läuft bzw. bei ungültigem Input wirft.
 */
class RtfToHtmlAgentTest {

    @TempDir
    File tempDir;

    private RtfToHtmlAgent uut;

    @BeforeEach
    void setUp() {
        uut = new RtfToHtmlAgent();
    }

    private File writeRtf(String content) throws Exception {
        File f = new File(tempDir, "test.rtf");
        Files.writeString(f.toPath(), content);
        return f;
    }

    @Test
    void sourceFormatIsRtf() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.RTF);
    }

    @Test
    void targetFormatIsHtml() {
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.HTML);
    }

    @Test
    void estimateCostsIsSimple() {
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(new File("x.rtf"));
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.SIMPLE);
    }

    @Test
    void estimateQuantityIsOne() {
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(new File("x.rtf"));
        assertThat(uut.estimateQuantity(artifakt)).isEqualTo(1);
    }

    @Test
    void convertSucceedsForValidRtf() throws Exception {
        File rtf = writeRtf("{\\rtf1\\ansi\\deff0{\\fonttbl{\\f0 Arial;}}Hello RTF World}");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(rtf);

        assertThatCode(() -> uut.convert(root))
                .as("Gültiges RTF darf keine Exception werfen")
                .doesNotThrowAnyException();
    }

    @Test
    void convertThrowsRuntimeExceptionForMissingFile() {
        // Tikas RTFParser ist extrem tolerant (wirft auch bei kaputtem Inhalt
        // keine Exception), daher wird der Fehlerpfad ueber eine fehlende
        // Datei erzwungen: FileInputStream -> FileNotFoundException -> catch
        File missing = new File(tempDir, "missing.rtf");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(missing);

        assertThatThrownBy(() -> uut.convert(root))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Fehler bei RTF -> HTML Konvertierung")
                .hasCauseInstanceOf(java.io.FileNotFoundException.class);
    }
}
