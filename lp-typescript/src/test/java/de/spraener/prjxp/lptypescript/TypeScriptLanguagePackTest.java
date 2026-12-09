package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackProvider;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.lptypescript.graph.TypeScriptCodeGraphBuilder;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;
import java.util.ServiceLoader;

import static org.assertj.core.api.Assertions.assertThat;

class TypeScriptLanguagePackTest {

    private final TypeScriptLanguagePack uut = new TypeScriptLanguagePack();

    @Test
    void languageIsTypeScript() {
        assertThat(uut.language()).isEqualTo("typescript");
    }

    @Test
    void mimeTypeIsTypeScriptCode() {
        assertThat(uut.mimeType()).isEqualTo("text/x-typescript-code");
    }

    @Test
    void findsTheChunkerForTypeScriptFiles() {
        assertThat(uut.findPxChunkers(new File("Example.ts"))).hasSize(1);
    }

    @Test
    void noChunkerForOtherFiles() {
        // The host chunker matched ".ts" only — do not widen to ".tsx"/".jsx" here,
        // that would change chunking behaviour and is a separate feature.
        assertThat(uut.findPxChunkers(new File("Example.tsx"))).isEmpty();
        assertThat(uut.findPxChunkers(new File("Example.jsx"))).isEmpty();
        assertThat(uut.findPxChunkers(new File("Example.java"))).isEmpty();
    }

    @Test
    void retrieverAndFileViewProviderArePresent() {
        assertThat(uut.retriever()).isPresent();
        assertThat(uut.retriever().orElseThrow()).isInstanceOf(TypeScriptRetriever.class);
        assertThat(uut.fileViewProvider()).isPresent();
        assertThat(uut.fileViewProvider().orElseThrow()).isInstanceOf(TypeScriptFileViewProvider.class);
    }

    @Test
    void codeGraphIsPresentAndNoSourceSkeletonizer() {
        assertThat(uut.codeGraph()).isPresent();
        assertThat(uut.codeGraph().orElseThrow()).isInstanceOf(TypeScriptCodeGraphBuilder.class);
        assertThat(uut.sourceSkeletonizer()).isEmpty();
    }

    @Test
    void bindReplacesTheRetriever() {
        GoldenRetriever before = uut.retriever().orElseThrow();
        uut.bind(new PxChunkDaoProvider(List.of()));
        GoldenRetriever after = uut.retriever().orElseThrow();

        assertThat(after).isNotSameAs(before);
        assertThat(after).isInstanceOf(TypeScriptRetriever.class);
    }

    @Test
    void providerCreatesThePack() {
        assertThat(new TypeScriptLanguagePackProvider().create()).isInstanceOf(TypeScriptLanguagePack.class);
    }

    @Test
    void serviceLoaderFindsExactlyOneProvider() {
        List<LanguagePackProvider> providers = ServiceLoader.load(LanguagePackProvider.class).stream()
                .map(ServiceLoader.Provider::get)
                .toList();

        assertThat(providers).hasSize(1);
        assertThat(providers.get(0)).isInstanceOf(TypeScriptLanguagePackProvider.class);
        assertThat(providers.get(0).create()).isInstanceOf(TypeScriptLanguagePack.class);
    }
}
