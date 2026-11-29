package de.spraener.prjxp.chuno.docs.pdf;

import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import de.spraener.prjxp.common.errorlog.PxLogService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class Pdf2MDWithTikaDocConversionAgentTest {

    @TempDir
    File tempDir;

    private PxLogService logService;
    private Pdf2MDWithTikaDocConversionAgent uut;

    @BeforeEach
    void setUp() {
        logService = mock(PxLogService.class);
        uut = new Pdf2MDWithTikaDocConversionAgent(logService);
    }

    @Test
    void sourceFormatIsPdf() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.PDF);
    }

    @Test
    void targetFormatIsMarkdown() {
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.MARK_DOWN);
    }

    @Test
    void estimateCostsIsSimpleMinusOneForTextPdf() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Some extractable text");
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(pdf);
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.SIMPLE - 1);
    }

    @Test
    void estimateCostsIsImpossibleForEmptyPdf() throws Exception {
        File pdf = TestPdfFactory.createEmptyPdf(tempDir);
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(pdf);
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.IMPOSSIBLE);
    }

    @Test
    void estimateQuantityIsOne() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Some text");
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(pdf);
        assertThat(uut.estimateQuantity(artifakt)).isEqualTo(1);
    }

    @Test
    void convertAddsMarkdownChildWithExtractedContent() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Hello PrjXp Tika text");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(pdf);

        uut.convert(root);

        assertThat(root.getChilds()).hasSize(1);
        DocArtifakt<?, ?> child = root.getChilds().get(0);
        assertThat(child.getFormat()).isEqualTo(DocArtifaktType.MARK_DOWN);
        assertThat(child.getId()).isEqualTo(pdf.getAbsolutePath() + ".md");
        assertThat(child.getParentId()).isEqualTo(root.getId());
        assertThat((String) child.getData()).contains("Hello PrjXp Tika text");
        verify(logService, never()).error(any(Exception.class), anyString(), any(), any());
    }

    @Test
    void convertLogsErrorForMissingFile() {
        File missing = new File(tempDir, "does-not-exist.pdf");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(missing);

        uut.convert(root); // Exception wird intern per Log-Service behandelt

        verify(logService).error(any(Exception.class), anyString(), any(), any());
        assertThat(root.getChilds()).isNull();
    }
}
