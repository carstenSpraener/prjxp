package de.spraener.prjxp.chuno.docs;

import de.spraener.prjxp.chuno.docs.model.ConversionAccuracy;
import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import de.spraener.prjxp.common.chat.KIChat;
import de.spraener.prjxp.common.chat.KIChatProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link Image2MDConversionAgent}.
 *
 * Der KIChatProvider wird gemockt, da die Vision-Konvertierung einen externen
 * (lokalen) KI-Dienst benötigt, der in der CI nicht erreichbar ist. Alle drei
 * Pfade (kein Modell, erfolgreiches OCR, Fehler im Modell) sind damit
 * deterministisch testbar.
 */
class Image2MDConversionAgentTest {

    private KIChatProvider chatProvider;
    private Image2MDConversionAgent uut;

    @BeforeEach
    void setUp() {
        chatProvider = mock(KIChatProvider.class);
        uut = new Image2MDConversionAgent(chatProvider);
    }

    private DocArtifakt<BufferedImage, String> imageArtifakt() {
        File f = new File("some/image.png");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(f);
        DocArtifakt<BufferedImage, String> img = new DocArtifakt<>(root);
        img.setId("some/image.png");
        img.setFormat(DocArtifaktType.BUFFERED_IMAGE);
        img.setData(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB));
        return img;
    }

    @Test
    void accuracyIsLocalAiDriven() {
        assertThat(uut.accuracy()).isEqualTo(ConversionAccuracy.LOCAL_AI_DRIVEN);
    }

    @Test
    void formatsAreBufferedImageToMarkdown() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.BUFFERED_IMAGE);
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.MARK_DOWN);
    }

    @Test
    void estimateCostsScalesWithChildQuantityEstimation() {
        DocArtifakt<BufferedImage, String> img = imageArtifakt();
        img.setChildQuantityEstimation(3);

        assertThat(uut.estimateCosts(img)).isEqualTo(3 * CostEstimation.AI_OCR_COSTS);
    }

    @Test
    void estimateQuantityIsOne() {
        assertThat(uut.estimateQuantity(imageArtifakt())).isEqualTo(1);
    }

    @Test
    void convertWithoutVisionModelYieldsErrorText() {
        when(chatProvider.getByStereotype("vision")).thenReturn(Optional.empty());
        DocArtifakt<BufferedImage, String> img = imageArtifakt();

        uut.convert(img);

        assertThat(img.getChilds()).hasSize(1);
        DocArtifakt<String, ?> child = img.getChilds().get(0);
        assertThat(child.getId()).isEqualTo("some/image.png.md");
        assertThat(child.getFormat()).isEqualTo(DocArtifaktType.MARK_DOWN);
        assertThat(child.getParentId()).isEqualTo("some/image.png");
        assertThat(child.getData()).isEqualTo("Fehler: Kein Vision-Modell konfiguriert");
    }

    @Test
    void convertWithVisionModelStoresOcrText() {
        KIChat chat = mock(KIChat.class);
        when(chatProvider.getByStereotype("vision")).thenReturn(Optional.of(chat));
        when(chat.analyzeImage(any(BufferedImage.class))).thenReturn("OCR-Text");
        DocArtifakt<BufferedImage, String> img = imageArtifakt();

        uut.convert(img);

        assertThat(img.getChilds()).hasSize(1);
        assertThat(img.getChilds().get(0).getData()).isEqualTo("OCR-Text");
    }

    @Test
    void convertCatchesExceptionFromVisionModel() {
        KIChat chat = mock(KIChat.class);
        when(chatProvider.getByStereotype("vision")).thenReturn(Optional.of(chat));
        when(chat.analyzeImage(any(BufferedImage.class))).thenThrow(new RuntimeException("vision down"));
        DocArtifakt<BufferedImage, String> img = imageArtifakt();

        // Die Exception wird geschluckt (Fehlerpfad) und propagiert nicht
        uut.convert(img);

        // Produktionsverhalten: im Fehlerfall wird das konvertierte Artifakt
        // NICHT als Child angehängt (addChild steht vor dem try-Block-Ende,
        // die Exception tritt davor auf) -> childs bleibt null
        assertThat(img.getChilds()).isNull();
    }
}
