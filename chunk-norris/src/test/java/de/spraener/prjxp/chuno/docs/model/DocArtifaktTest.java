package de.spraener.prjxp.chuno.docs.model;

import org.junit.jupiter.api.Test;

import java.io.File;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Tests for {@link DocArtifakt}.
 *
 * Wildcard-Capture-Probleme (z.B. bei {@code addChild}/{@code replace} auf
 * {@code DocArtifakt<File, ?>}) werden wie in den übrigen Tests mit Raw-Typen
 * vermieden.
 */
class DocArtifaktTest {

    @SuppressWarnings({"rawtypes", "unchecked"})
    private DocArtifakt createRoot(String path) {
        return DocArtifakt.createRoot(new File(path));
    }

    @Test
    void constructorWithNullParentThrows() {
        assertThatThrownBy(() -> new DocArtifakt<Object, Object>(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("Parent must not be null");
    }

    @Test
    void constructorCopiesParentId() {
        DocArtifakt<File, ?> root = DocArtifakt.createRoot(new File("/tmp/x.pdf"));

        DocArtifakt<?, ?> child = new DocArtifakt<>(root);

        assertThat(child.getParentId()).isEqualTo("/tmp/x.pdf");
    }

    @Test
    void createRootSetsIdDataAndFormat() {
        File f = new File("/tmp/report.docx");

        DocArtifakt<File, ?> root = DocArtifakt.createRoot(f);

        assertThat(root.getId()).isEqualTo("/tmp/report.docx");
        assertThat(root.getData()).isSameAs(f);
        assertThat(root.getFormat()).isEqualTo(DocArtifaktType.WORD_DOCX);
    }

    @Test
    void addChildAppendsChildAndSetsParentId() {
        DocArtifakt root = createRoot("/tmp/x.pdf");
        DocArtifakt child = new DocArtifakt(root);
        child.setId("child-1");

        DocArtifakt result = root.addChild(child);

        assertThat(result).isSameAs(root);
        assertThat(root.getChilds()).containsExactly(child);
        assertThat(child.getParentId()).isEqualTo("/tmp/x.pdf");
    }

    @Test
    void addChildInitialisesNullChildList() {
        DocArtifakt root = createRoot("/tmp/x.pdf");
        assertThat(root.getChilds()).isNull();

        DocArtifakt child = new DocArtifakt(root);
        root.addChild(child);

        assertThat(root.getChilds()).hasSize(1);
    }

    @Test
    void replaceSwapsExistingChild() {
        DocArtifakt root = createRoot("/tmp/x.pdf");
        DocArtifakt child = new DocArtifakt(root);
        child.setId("c1");
        root.addChild(child);
        DocArtifakt replacement = new DocArtifakt(root);
        replacement.setId("c2");

        DocArtifakt result = root.replace(child, replacement);

        assertThat(result).isSameAs(root);
        assertThat(root.getChilds()).containsExactly(replacement);
    }

    @Test
    void replaceIgnoresChildThatIsNotPresent() {
        DocArtifakt root = createRoot("/tmp/x.pdf");
        // childs muss initialisiert sein (replace() ruft childs.indexOf(...) auf)
        DocArtifakt existing = new DocArtifakt(root);
        existing.setId("existing");
        root.addChild(existing);
        DocArtifakt stranger = new DocArtifakt(root);
        stranger.setId("stranger");

        root.replace(stranger, stranger);

        // Der Fremde war nicht in der Liste -> nichts passiert
        assertThat(root.getChilds()).containsExactly(existing);
    }

    @Test
    void setPostConversionActionIsChainableAndInvokable() {
        DocArtifakt<File, String> artifakt = new DocArtifakt<>(
                DocArtifakt.createRoot(new File("/tmp/x.pdf")));
        boolean[] invoked = {false};

        DocArtifakt<File, String> result = artifakt.setPostConversionAction(da -> invoked[0] = true);

        assertThat(result).isSameAs(artifakt);
        artifakt.getPostConversionAction().accept(artifakt);
        assertThat(invoked[0]).isTrue();
    }

    @Test
    void defaultPostConversionActionIsNoOp() {
        DocArtifakt<File, String> artifakt = new DocArtifakt<>(
                DocArtifakt.createRoot(new File("/tmp/x.pdf")));

        // darf nicht werfen
        artifakt.getPostConversionAction().accept(artifakt);
    }
}
