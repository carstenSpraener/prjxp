package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class JclLanguagePackTest {

    private final JclLanguagePack pack = new JclLanguagePack();

    @Test
    void languageAndMime() {
        assertThat(pack.language()).isEqualTo("jcl");
        assertThat(pack.mimeType()).isEqualTo("text/x-jcl-code");
    }

    @Test
    void declaredExtensionsAreExactlyTheOnesTheChunkersClaim() {
        assertThat(pack.fileExtensions()).containsExactlyInAnyOrder("jcl", "prc", "proc");
        for (String extension : pack.fileExtensions()) {
            for (String variant : new String[]{extension, extension.toUpperCase()}) {
                assertThat(pack.findPxChunkers(new File("probe." + variant)))
                        .as("extension %s must be chunked", variant)
                        .hasSize(1);
            }
        }
        assertThat(pack.findPxChunkers(new File("probe.cbl"))).isEmpty();
        assertThat(pack.findPxChunkers(new File("probe"))).isEmpty();
    }

    @Test
    void exposesAllFourOptionalCapabilities() {
        assertThat(pack.retriever()).isPresent();
        assertThat(pack.retriever().orElseThrow()).isInstanceOf(JclRetriever.class);
        assertThat(pack.fileViewProvider()).isPresent();
        assertThat(pack.fileViewProvider().orElseThrow()).isInstanceOf(JclFileViewProvider.class);
        assertThat(pack.sourceSkeletonizer()).isPresent();
        assertThat(pack.sourceSkeletonizer().orElseThrow()).isInstanceOf(JclSourceSkeletonizer.class);
        assertThat(pack.codeGraph()).isPresent();
        assertThat(pack.codeGraph().orElseThrow()).isInstanceOf(JclCodeGraphBuilder.class);
    }

    @Test
    void bindSwapsInStoreAwareRetriever() {
        JclRetriever before = (JclRetriever) pack.retriever().orElseThrow();
        PxChunkDaoProvider provider = new TestChunkDaoProvider(new InMemoryChunkDao());
        pack.bind(provider);
        JclRetriever after = (JclRetriever) pack.retriever().orElseThrow();
        assertThat(after).isNotSameAs(before);
    }

    @Test
    void bindWithNullKeepsUsableRetriever() {
        pack.bind(null);
        assertThat(pack.retriever()).isPresent();
        assertThat(pack.retriever().orElseThrow()).isInstanceOf(JclRetriever.class);
    }

    @Test
    void findPxChunkers_matchesByExtension() {
        assertThat(pack.findPxChunkers(new File("Foo.jcl"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.prc"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.proc"))).hasSize(1);
        assertThat(pack.findPxChunkers(new File("Foo.java"))).isEmpty();
    }

    @Test
    void semanticGraphNodeIsJobLevelOnly() {
        assertThat(pack.isSemanticGraphNode(JclLanguagePack.MIME_TYPE, meta("job"))).isTrue();
        assertThat(pack.isSemanticGraphNode(JclLanguagePack.MIME_TYPE, meta("step"))).isFalse();
        assertThat(pack.isSemanticGraphNode(JclLanguagePack.MIME_TYPE, meta("proc"))).isFalse();
        assertThat(pack.isSemanticGraphNode(JclLanguagePack.MIME_TYPE, meta("procStep"))).isFalse();
        assertThat(pack.isSemanticGraphNode(JclLanguagePack.MIME_TYPE, Map.of())).isFalse();
        assertThat(pack.isSemanticGraphNode("text/x-cobol-code", meta("job"))).isFalse();
    }

    private static Map<String, String> meta(String section) {
        return Map.of(PxChunk.metadataFieldKey(JclCodeSection.METADATA_KEY), section);
    }
}
