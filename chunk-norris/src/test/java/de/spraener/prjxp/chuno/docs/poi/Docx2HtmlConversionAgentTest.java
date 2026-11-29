package de.spraener.prjxp.chuno.docs.poi;

import de.spraener.prjxp.chuno.docs.model.CostEstimation;
import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link Docx2HtmlConversionAgent}.
 *
 * Die DOCX wird zur Laufzeit aus dem Test-Resource {@code WordTestDoc.docx}
 * nach {@code @TempDir} kopiert (kein Netzwerk, keine neuen Fixtures).
 */
class Docx2HtmlConversionAgentTest {

    @TempDir
    File tempDir;

    private Docx2HtmlConversionAgent uut;

    @BeforeEach
    void setUp() {
        uut = new Docx2HtmlConversionAgent();
    }

    private File copyWordTestDoc() throws IOException {
        File target = new File(tempDir, "WordTestDoc.docx");
        try (InputStream in = getClass().getResourceAsStream("/WordTestDoc.docx")) {
            assertThat(in).as("Test-Resource WordTestDoc.docx muss vorhanden sein").isNotNull();
            Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }
        return target;
    }

    @Test
    void sourceFormatIsWordDocx() {
        assertThat(uut.getSourceFormat()).isEqualTo(DocArtifaktType.WORD_DOCX);
    }

    @Test
    void targetFormatIsHtml() {
        assertThat(uut.getTargetFormat()).isEqualTo(DocArtifaktType.HTML);
    }

    @Test
    void estimateCostsIsSimple() {
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(new File("x.docx"));
        assertThat(uut.estimateCosts(artifakt)).isEqualTo(CostEstimation.SIMPLE);
    }

    @Test
    void estimateQuantityIsOne() {
        DocArtifakt<File, ?> artifakt = DocArtifakt.createRoot(new File("x.docx"));
        assertThat(uut.estimateQuantity(artifakt)).isEqualTo(1);
    }

    @Test
    void convertProducesHtmlChild() throws Exception {
        File docx = copyWordTestDoc();
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(docx);

        uut.convert(root);

        assertThat(root.getChilds()).hasSize(1);
        DocArtifakt<?, ?> child = root.getChilds().get(0);
        assertThat(child.getFormat()).isEqualTo(DocArtifaktType.HTML);
        assertThat(child.getId()).isEqualTo(docx.getAbsolutePath() + ".html");
        assertThat(child.getParentId()).isEqualTo(root.getId());

        String html = (String) child.getData();
        assertThat(html)
                .contains("Title Of Document")
                .contains("Lorem ipsum");
    }

    @Test
    void convertThrowsRuntimeExceptionForInvalidDocx() throws Exception {
        File fake = new File(tempDir, "fake.docx");
        Files.writeString(fake.toPath(), "this is definitely not a docx file");
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(fake);

        assertThatThrownBy(() -> uut.convert(root))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Fehler bei DOCX-HTML Konvertierung");

        assertThat(root.getChilds()).isNull();
    }
}
