package de.spraener.prjxp.chuno.docs.pdf;

import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.util.ReflectionTestUtils;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyFloat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class Pdf2ImageConversionAgentTest {

    @TempDir
    File tempDir;

    private Pdf2ImageConversionAgent uut;

    @BeforeEach
    void setUp() {
        uut = new Pdf2ImageConversionAgent();
    }

    @Test
    void sourceFormatIsPdf() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.PDF);
    }

    @Test
    void targetFormatIsBufferedImage() {
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.BUFFERED_IMAGE);
    }

    @Test
    void estimateCostsIsImageOfPageCosts() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Some text");
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(pdf);
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.IMAGE_OF_PAGE_COSTS);
    }

    @Test
    void estimateQuantityReturnsPageCountAndSetsEstimation() throws Exception {
        File pdf = TestPdfFactory.createPdf(tempDir, List.of("Page one text", "Page two text"));
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(pdf);

        assertThat(uut.estimateQuantity(artifakt)).isEqualTo(2);
        assertThat(artifakt.getChildQuantityEstimation()).isEqualTo(2);
    }

    @Test
    void estimateQuantityIsZeroForCorruptPdf() throws Exception {
        File corrupt = TestPdfFactory.createCorruptPdf(tempDir);
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(corrupt);

        assertThat(uut.estimateQuantity(artifakt)).isZero();
        assertThat(artifakt.getChildQuantityEstimation()).isZero();
    }

    @Test
    void convertSinglePageProducesRenderableImage() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Image page text");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(pdf);

        uut.convert(root);

        assertThat(root.getChilds()).hasSize(1);
        DocArtifakt<?, ?> child = root.getChilds().get(0);
        assertThat(child.getFormat()).isEqualTo(DocArtifaktType.BUFFERED_IMAGE);
        assertThat(child.getId()).isEqualTo(pdf.getAbsolutePath() + ".Image[0]");
        assertThat(child.getParentId()).isEqualTo(root.getId());

        // getData() rendert die Seite (300 DPI, A4 => groesse > 100px)
        BufferedImage img = (BufferedImage) child.getData();
        assertThat(img.getWidth()).isGreaterThan(100);
        assertThat(img.getHeight()).isGreaterThan(100);

        // get() ist idempotent aufrufbar
        BufferedImage imgAgain = (BufferedImage) child.getData();
        assertThat(imgAgain.getWidth()).isEqualTo(img.getWidth());
    }

    @Test
    void convertMultiPageProducesOneChildPerPage() throws Exception {
        File pdf = TestPdfFactory.createPdf(tempDir, List.of("Page one text", "Page two text"));
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(pdf);

        uut.convert(root);

        assertThat(root.getChilds()).hasSize(2);
        assertThat(root.getChilds().get(0).getId()).isEqualTo(pdf.getAbsolutePath() + ".Image[0]");
        assertThat(root.getChilds().get(1).getId()).isEqualTo(pdf.getAbsolutePath() + ".Image[1]");
    }

    @Test
    void convertSetsPostConversionActionWhichClosesContext() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Image page text");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(pdf);

        uut.convert(root);

        assertThat(root.getPostConversionAction()).isNotNull();
        // Raw-Typ vermeidet das Wildcard-Capture-Problem (wie in DocContentCollector)
        @SuppressWarnings({"rawtypes", "unchecked"})
        DocArtifakt rawRoot = root;
        rawRoot.getPostConversionAction().accept(rawRoot); // schliesst den Kontext, darf nicht werfen
    }

    @Test
    void convertThrowsRuntimeExceptionForCorruptPdf() throws Exception {
        File corrupt = TestPdfFactory.createCorruptPdf(tempDir);
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(corrupt);

        assertThatThrownBy(() -> uut.convert(root))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Failed to load PDF document");
    }

    @Test
    void contextCloseSucceedsForLoadedDocument() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "x");
        Pdf2ImageConversionAgent.Pdf2ImageContext context = uut.new Pdf2ImageContext(pdf);

        context.close(); // darf keine Exception werfen
    }

    @Test
    void contextCloseSwallowsIOExceptionFromDocument() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "x");
        Pdf2ImageConversionAgent.Pdf2ImageContext context = uut.new Pdf2ImageContext(pdf);

        PDDocument failingDocument = mock(PDDocument.class);
        doThrow(new IOException("close failed")).when(failingDocument).close();
        when(failingDocument.getDocumentId()).thenReturn(123L);
        ReflectionTestUtils.setField(context, "document", failingDocument);

        context.close(); // IOException wird geschluckt (Log-Zweig)
        verify(failingDocument).close();
    }

    @Test
    void imageSupplierThrowsRuntimeExceptionWhenRenderingFails() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "x");
        Pdf2ImageConversionAgent.Pdf2ImageContext context = uut.new Pdf2ImageContext(pdf);

        PDFRenderer failingRenderer = mock(PDFRenderer.class);
        when(failingRenderer.renderImageWithDPI(anyInt(), anyFloat(), any(ImageType.class)))
                .thenThrow(new IOException("render failed"));
        ReflectionTestUtils.setField(context, "renderer", failingRenderer);

        Pdf2ImageConversionAgent.ImageSupplier supplier = uut.new ImageSupplier(context, 0);

        assertThatThrownBy(supplier::get).isInstanceOf(RuntimeException.class);
    }
}
