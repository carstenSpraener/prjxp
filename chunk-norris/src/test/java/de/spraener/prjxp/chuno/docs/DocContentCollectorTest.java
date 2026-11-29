package de.spraener.prjxp.chuno.docs;

import de.spraener.prjxp.chuno.docs.model.DocArtifakt;
import de.spraener.prjxp.chuno.docs.model.DocArtifaktType;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link DocContentCollector}.
 */
class DocContentCollectorTest {

    @SuppressWarnings({"rawtypes", "unchecked"})
    private DocArtifakt buildTree() {
        DocArtifakt root = DocArtifakt.createRoot(new File("/tmp/doc.pdf"));
        root.setFormat(DocArtifaktType.PDF);

        DocArtifakt htmlChild = new DocArtifakt(root);
        htmlChild.setId("doc.pdf.html");
        htmlChild.setFormat(DocArtifaktType.HTML);
        htmlChild.setData("<html>html content</html>");
        root.addChild(htmlChild);

        DocArtifakt mdChild = new DocArtifakt(root);
        mdChild.setId("doc.pdf.md");
        mdChild.setFormat(DocArtifaktType.MARK_DOWN);
        mdChild.setData("# markdown content");
        root.addChild(mdChild);

        return root;
    }

    @Test
    void classIsInstantiable() {
        // Die Klasse hat nur statische Methoden; die Instanziierung deckt
        // den impliziten Default-Konstruktor ab.
        assertThat(new DocContentCollector()).isNotNull();
    }

    @Test
    void collectTextContentAggregatesOnlyMatchingFormats() {
        DocArtifakt root = buildTree();

        String html = DocContentCollector.collectTextContent(root, DocArtifaktType.HTML);
        String md = DocContentCollector.collectTextContent(root, DocArtifaktType.MARK_DOWN);
        String pdf = DocContentCollector.collectTextContent(root, DocArtifaktType.PDF);

        assertThat(html).isEqualTo("<html>html content</html>");
        assertThat(md).isEqualTo("# markdown content");
        // Der Root (PDF) trägt eine File-Datenreferenz -> wird als String angehängt
        assertThat(pdf).isEqualTo("/tmp/doc.pdf");
    }

    @Test
    void collectContentInvokesConsumerForMatchingFormat() {
        DocArtifakt root = buildTree();
        List<String> seen = new ArrayList<>();

        DocContentCollector.collectContent(root, DocArtifaktType.MARK_DOWN,
                da -> seen.add(String.valueOf(da.getData())));

        assertThat(seen).containsExactly("# markdown content");
    }

    @Test
    void collectContentInvokesPostConversionActionForEveryArtifakt() {
        DocArtifakt root = buildTree();
        List<String> visited = new ArrayList<>();
        root.setPostConversionAction(da -> visited.add("root"));
        // Kinder nutzen die Default-NoOp-Action

        DocContentCollector.collectContent(root, DocArtifaktType.MARK_DOWN, da -> { });

        assertThat(visited).containsExactly("root");
    }
}
