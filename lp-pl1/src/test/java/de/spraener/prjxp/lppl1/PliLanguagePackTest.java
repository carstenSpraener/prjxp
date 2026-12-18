package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.common.retrieval.GoldenRetriever;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Exercises every capability the pack exposes to the host. */
class PliLanguagePackTest {

    private final PliLanguagePack uut = new PliLanguagePack();

    @Test
    void identity() {
        assertThat(uut.language()).isEqualTo("pli");
        assertThat(uut.mimeType()).isEqualTo("text/x-pl1-code");
        assertThat(uut.prose()).isFalse();
    }

    @Test
    void declaredExtensionsAreExactlyTheOnesTheChunkersClaim() {
        assertThat(uut.fileExtensions()).containsExactlyInAnyOrder("pli", "pl1");
        for (String extension : uut.fileExtensions()) {
            for (String variant : new String[]{extension, extension.toUpperCase()}) {
                assertThat(uut.findPxChunkers(new File("probe." + variant)))
                        .as("extension %s must be chunked", variant)
                        .hasSize(1);
            }
        }
        assertThat(uut.findPxChunkers(new File("probe.cbl"))).isEmpty();
        assertThat(uut.findPxChunkers(new File("probe"))).isEmpty();
    }

    @Test
    void findPxChunkers_matchesPliOnly() {
        assertThat(uut.findPxChunkers(new File("A.pli")).count()).isEqualTo(1);
        assertThat(uut.findPxChunkers(new File("A.pl1")).count()).isEqualTo(1);
        assertThat(uut.findPxChunkers(new File("A.java")).count()).isZero();
        assertThat(uut.findPxChunkers(new File("A.cbl")).count()).isZero();
    }

    @Test
    void postWalkChunkers_empty() {
        assertThat(uut.listPostWalkChunkers().count()).isZero();
    }

    @Test
    void exposesAllCapabilities() {
        assertThat(uut.codeGraph()).isPresent();
        assertThat(uut.codeGraph().get()).isInstanceOf(PliCodeGraphBuilder.class);
        assertThat(uut.retriever()).isPresent();
        assertThat(uut.retriever().get()).isInstanceOf(PliRetriever.class);
        assertThat(uut.fileViewProvider()).isPresent();
        assertThat(uut.fileViewProvider().get()).isInstanceOf(PliFileViewProvider.class);
        assertThat(uut.sourceSkeletonizer()).isPresent();
        assertThat(uut.sourceSkeletonizer().get()).isInstanceOf(PliSourceSkeletonizer.class);
    }

    @Test
    void bind_swapsInStoreAwareRetriever() {
        // before binding: the no-arg retriever (no dao)
        GoldenRetriever before = uut.retriever().orElseThrow();

        uut.bind(new TestChunkDaoProvider(new InMemoryChunkDao()));

        GoldenRetriever after = uut.retriever().orElseThrow();
        assertThat(after).isInstanceOf(PliRetriever.class);
        // a fresh, store-aware instance (not the pre-binding one)
        assertThat(after).isNotSameAs(before);
    }

    @Test
    void capabilityTypesMatchHostContracts() {
        CodeGraphBuilder graph = uut.codeGraph().orElseThrow();
        assertThat(graph.matches(new File("A.pli"))).isTrue();
        assertThat(graph.matches(new File("A.java"))).isFalse();

        PxChunker chunker = uut.findPxChunkers(new File("A.pli")).findFirst().orElseThrow();
        assertThat(chunker.matches(new File("A.pli"))).isTrue();

        FileViewProvider view = uut.fileViewProvider().orElseThrow();
        assertThat(view.language()).isEqualTo("pli");
        assertThat(view.mimeType()).isEqualTo("text/x-pl1-code");

        SourceSkeletonizer skeleton = uut.sourceSkeletonizer().orElseThrow();
        assertThat(skeleton.supports(new File("A.pli"), "pli")).isTrue();
    }

    @Test
    void semanticGraphNodeIsProcedureLevelOnly() {
        assertThat(uut.isSemanticGraphNode(PliLanguagePack.MIME_TYPE, meta("procedure"))).isTrue();
        assertThat(uut.isSemanticGraphNode(PliLanguagePack.MIME_TYPE, meta("header"))).isFalse();
        assertThat(uut.isSemanticGraphNode(PliLanguagePack.MIME_TYPE, meta("label"))).isFalse();
        assertThat(uut.isSemanticGraphNode(PliLanguagePack.MIME_TYPE, meta("rawFile"))).isFalse();
        assertThat(uut.isSemanticGraphNode(PliLanguagePack.MIME_TYPE, Map.of())).isFalse();
        assertThat(uut.isSemanticGraphNode("text/x-cobol-code", meta("procedure"))).isFalse();
    }

    private static Map<String, String> meta(String section) {
        return Map.of(PxChunk.metadataFieldKey(PliCodeSection.METADATA_KEY), section);
    }
}
