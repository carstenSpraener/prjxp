package de.spraener.prjxp.chuno.docs.pdf;

import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;

import static org.assertj.core.api.Assertions.assertThat;

class Pdf2TextConversionAgentTest {

    @TempDir
    File tempDir;

    private Pdf2TextConversionAgent uut;

    @BeforeEach
    void setUp() {
        uut = new Pdf2TextConversionAgent();
    }

    @Test
    void sourceFormatIsPdf() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.PDF);
    }

    @Test
    void targetFormatIsText() {
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.TEXT);
    }

    @Test
    void isPdfWithTextReturnsTrueForTextPdf() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Hello PrjXp PDF text");
        assertThat(Pdf2TextConversionAgent.isPdfWithText(pdf)).isTrue();
    }

    @Test
    void isPdfWithTextReturnsFalseForEmptyPage() throws Exception {
        File pdf = TestPdfFactory.createEmptyPdf(tempDir);
        assertThat(Pdf2TextConversionAgent.isPdfWithText(pdf)).isFalse();
    }

    @Test
    void isPdfWithTextReturnsFalseForMissingFile() {
        File missing = new File(tempDir, "does-not-exist.pdf");
        assertThat(Pdf2TextConversionAgent.isPdfWithText(missing)).isFalse();
    }

    @Test
    void isPdfWithTextReturnsFalseForCorruptPdf() throws Exception {
        File corrupt = TestPdfFactory.createCorruptPdf(tempDir);
        assertThat(Pdf2TextConversionAgent.isPdfWithText(corrupt)).isFalse();
    }

    @Test
    void estimateCostsIsSimpleForTextPdf() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Some extractable text");
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(pdf);
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.SIMPLE);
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
    void convertAddsTextChildWithExtractedContent() throws Exception {
        File pdf = TestPdfFactory.createTextPdf(tempDir, "Hello PrjXp PDF text");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(pdf);

        uut.convert(root);

        assertThat(root.getChilds()).hasSize(1);
        DocArtifakt<?, ?> child = root.getChilds().get(0);
        assertThat(child.getFormat()).isEqualTo(DocArtifaktType.TEXT);
        assertThat(child.getId()).isEqualTo(pdf.getAbsolutePath() + ".txt");
        assertThat(child.getParentId()).isEqualTo(root.getId());
        assertThat((String) child.getData()).contains("Hello PrjXp PDF text");
    }

    @Test
    void convertSwallowsIOExceptionForCorruptPdf() throws Exception {
        File corrupt = TestPdfFactory.createCorruptPdf(tempDir);
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(corrupt);

        uut.convert(root); // muss keine Exception werfen

        // addChild() liegt im try-Block: bei IOException wird kein Kind angehaengt
        assertThat(root.getChilds()).isNull();
    }
}
