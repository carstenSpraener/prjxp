package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import dev.langchain4j.data.document.Metadata;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The typed code graph only exists for code projects. Telling a docs-only project to
 * "reindex" sends an agent into a pointless 30k-chunk run; the message must say what is
 * actually missing.
 */
class GraphAvailabilityTest {

    @TempDir
    Path tempDir;

    private LuceneEmbeddingStore store;
    private LanguagePackRegistry languagePacks;
    private GraphAvailability uut;

    @BeforeEach
    void setUp() {
        store = new LuceneEmbeddingStore(tempDir.resolve("index"), 3);
        languagePacks = mock(LanguagePackRegistry.class);
        LanguagePack java = mock(LanguagePack.class);
        when(java.mimeType()).thenReturn("text/x-java-code");
        when(java.codeGraph()).thenReturn(Optional.of(mock(CodeGraphBuilder.class)));
        when(languagePacks.all()).thenReturn(List.of(java));
        uut = new GraphAvailability(store, languagePacks);
    }

    @AfterEach
    void tearDown() {
        store.close();
    }

    @Test
    void docsOnlyProjectIsNotToldToReindex() {
        addChunk("docs", "a.rst", "text/plain");
        addChunk("docs", "b.md", "text/markdown");

        String reason = uut.unavailableReason("docs");

        assertThat(reason).contains("keine Code-Dateien");
        assertThat(reason).doesNotContain("neu indizieren");
        assertThat(reason).contains("semanticGraphOverview");
    }

    @Test
    void codeProjectWithoutAGraphFileIsAskedToReindex() {
        addChunk("code", "de.ex.Foo", "text/x-java-code");

        assertThat(uut.unavailableReason("code")).contains("graph.json").contains("neu indizieren");
    }

    @Test
    void emptyProjectIsTreatedAsNotIndexed() {
        assertThat(uut.unavailableReason("empty")).contains("neu indizieren");
    }

    @Test
    void aBrokenLanguagePackRegistryFallsBackToTheGenericMessage() {
        addChunk("docs", "a.rst", "text/plain");
        when(languagePacks.all()).thenThrow(new IllegalStateException("boom"));

        assertThat(uut.unavailableReason("docs")).contains("Graph nicht verfügbar");
    }

    private void addChunk(String project, String id, String mime) {
        Metadata metadata = new Metadata();
        metadata.put(PxChunk.PXCHUNK_ID, id);
        metadata.put(PxChunk.PXCHUNK_PROJECT, project);
        metadata.put(PxChunk.PXCHUNK_PART, "0");
        metadata.put(PxChunk.PXCHUNK_FILE, id);
        metadata.put(PxChunk.PXCHUNK_MIME_TYPE, mime);
        store.add(Embedding.from(new float[]{1f, 0f, 0f}), TextSegment.from(id, metadata));
    }
}
