package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.lpvisualbasic.graph.VisualBasicCodeGraphBuilder;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class VisualBasicLanguagePackTest {

    private final VisualBasicLanguagePack uut = new VisualBasicLanguagePack();

    @Test
    void languageIsVisualBasic() {
        assertThat(uut.language()).isEqualTo("visualbasic");
    }

    @Test
    void mimeTypeIsVisualBasicCode() {
        assertThat(uut.mimeType()).isEqualTo("text/x-visual-basic-code");
    }

    @Test
    void findsTheChunkerForVisualBasicFiles() {
        assertThat(uut.findPxChunkers(new File("Example.vb"))).hasSize(1);
    }

    @Test
    void noChunkerForOtherFiles() {
        assertThat(uut.findPxChunkers(new File("Example.java"))).isEmpty();
    }

    @Test
    void retrieverFileViewProviderAndSkeletonizerArePresent() {
        assertThat(uut.retriever()).isPresent();
        assertThat(uut.retriever().orElseThrow()).isInstanceOf(VisualBasicRetriever.class);
        assertThat(uut.fileViewProvider()).isPresent();
        assertThat(uut.fileViewProvider().orElseThrow()).isInstanceOf(VisualBasicFileViewProvider.class);
        assertThat(uut.sourceSkeletonizer()).isPresent();
        assertThat(uut.sourceSkeletonizer().orElseThrow()).isInstanceOf(VisualBasicSourceSkeletonizer.class);
    }

    @Test
    void codeGraphExposesTheVisualBasicBuilder() {
        assertThat(uut.codeGraph())
                .as("the pack must expose the VB code-graph builder")
                .isPresent()
                .hasValueSatisfying(builder -> {
                    assertThat(builder).isInstanceOf(VisualBasicCodeGraphBuilder.class);
                    assertThat(((CodeGraphBuilder) builder).matches(new File("Example.vb"))).isTrue();
                });
    }

    @Test
    void bindReplacesTheRetriever() {
        GoldenRetriever before = uut.retriever().orElseThrow();
        uut.bind(new PxChunkDaoProvider(List.of()));
        GoldenRetriever after = uut.retriever().orElseThrow();

        assertThat(after).isNotSameAs(before);
        assertThat(after).isInstanceOf(VisualBasicRetriever.class);
    }

    @Test
    void providerCreatesThePack() {
        assertThat(new VisualBasicLanguagePackProvider().create()).isInstanceOf(VisualBasicLanguagePack.class);
    }
}
