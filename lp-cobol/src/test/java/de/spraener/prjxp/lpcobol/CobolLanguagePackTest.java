package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class CobolLanguagePackTest {

    private final CobolLanguagePack pack = new CobolLanguagePack();

    @Test
    void languageAndMime() {
        assertThat(pack.language()).isEqualTo("cobol");
        assertThat(pack.mimeType()).isEqualTo("text/x-cobol-code");
    }

    @Test
    void declaredExtensionsAreExactlyTheOnesTheChunkersClaim() {
        assertThat(pack.fileExtensions()).containsExactlyInAnyOrder("cbl", "cob", "cpy", "bms");
        for (String extension : pack.fileExtensions()) {
            for (String variant : new String[]{extension, extension.toUpperCase()}) {
                File f = new File("probe." + variant);
                assertThat(pack.findPxChunkers(f))
                        .as("extension %s must be chunked", variant)
                        .hasSize(1);
            }
        }
        assertThat(pack.findPxChunkers(new File("probe.java"))).isEmpty();
        assertThat(pack.findPxChunkers(new File("probe"))).isEmpty();
    }

    @Test
    void exposesAllFourOptionalCapabilities() {
        assertThat(pack.retriever()).isPresent();
        assertThat(pack.retriever().orElseThrow()).isInstanceOf(CobolRetriever.class);
        assertThat(pack.fileViewProvider()).isPresent();
        assertThat(pack.fileViewProvider().orElseThrow()).isInstanceOf(CobolFileViewProvider.class);
        assertThat(pack.sourceSkeletonizer()).isPresent();
        assertThat(pack.sourceSkeletonizer().orElseThrow()).isInstanceOf(CobolSourceSkeletonizer.class);
        assertThat(pack.codeGraph()).isPresent();
        assertThat(pack.codeGraph().orElseThrow()).isInstanceOf(CobolCodeGraphBuilder.class);
    }

    @Test
    void bindSwapsInStoreAwareRetriever() {
        CobolRetriever before = (CobolRetriever) pack.retriever().orElseThrow();
        PxChunkDaoProvider provider = new TestChunkDaoProvider(new InMemoryChunkDao());
        pack.bind(provider);
        CobolRetriever after = (CobolRetriever) pack.retriever().orElseThrow();
        assertThat(after).isNotSameAs(before);
    }

    @Test
    void bindWithNullKeepsUsableRetriever() {
        pack.bind(null);
        assertThat(pack.retriever()).isPresent();
        assertThat(pack.retriever().orElseThrow()).isInstanceOf(CobolRetriever.class);
    }

    @Test
    void findPxChunkers_matchesByExtension() {
        assertThat(pack.findPxChunkers(new File("Foo.cbl"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.cob"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.cpy"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.bms"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.java"))).isEmpty();
    }

    @Test
    void semanticGraphNodeIsProgramLevelOnly() {
        assertThat(pack.isSemanticGraphNode("text/x-cobol-code", meta("program"))).isTrue();
        assertThat(pack.isSemanticGraphNode(CobolLanguagePack.MIME_TYPE, meta("paragraph"))).isFalse();
        assertThat(pack.isSemanticGraphNode(CobolLanguagePack.MIME_TYPE, meta("record"))).isFalse();
        assertThat(pack.isSemanticGraphNode(CobolLanguagePack.MIME_TYPE, meta("copybookRecord"))).isFalse();
        assertThat(pack.isSemanticGraphNode(CobolLanguagePack.MIME_TYPE, meta("bmsMap"))).isFalse();
        assertThat(pack.isSemanticGraphNode(CobolLanguagePack.MIME_TYPE, Map.of())).isFalse();
        assertThat(pack.isSemanticGraphNode("text/x-jcl-code", meta("program"))).isFalse();
    }

    private static Map<String, String> meta(String section) {
        return Map.of(PxChunk.metadataFieldKey(CobolCodeSection.METADATA_KEY), section);
    }
}
