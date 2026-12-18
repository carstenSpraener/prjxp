package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.FileView;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.mcp.hub.HubProjectRegistry;
import de.spraener.prjxp.mcp.hub.PipelineOrchestrator;
import de.spraener.prjxp.mcp.hub.ProjectStatus;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Phase 05 (Host wiring): end-to-end test with the REAL lp-visualbasic plugin JAR.
 *
 * <p>The full hub context (real {@link PipelineOrchestrator}, real Lucene index,
 * real search services) runs a Visual Basic fixture project through the complete
 * pipeline: plugin chunker (loaded via its own class loader from the staged
 * plugin JAR) → chunk JSONL → embedding (deterministic mock) → index swap.
 * Afterwards all search levels must find the VB chunks: vector search, grep
 * (language filter via the plugin's MIME) and readFile (the plugin's
 * {@code FileViewProvider} splices the full file back together).
 *
 * <p>The plugin JAR is staged by the {@code stageLpVisualbasicPlugin} Gradle task
 * (see build.gradle) and passed in via the {@code prjxp.visualbasic.e2e.pluginDir}
 * system property; only this test points {@code prjxp.language-packs.dir} at it.
 *
 * <p>While the built-in VB classes still exist (deleted in Phase 06), the plugin
 * pack wins over the built-in pack for language {@code visualbasic}; the registry
 * logs a warning. This test does not depend on the absence of the built-ins.
 *
 * <p>The embedding model is replaced via {@code @MockitoBean} (NOT a nested
 * {@code @Configuration}: a nested configuration class in a scanned package
 * would be picked up by the host's component scan in EVERY full-context test
 * and break bean registration).
 */
@SpringBootTest(properties = {
        "prjxp.hub.enabled=true",
        "prjxp.embeddingStoreLucene.vectorDimension=8",
        // The deterministic mock embeds raw strings; the real-model prompt would change the vector.
        "prjxp.embedding.queryPrompt="
})
class VisualBasicPluginEndToEndTest {

    /** Replaces the configured (Ollama) model: deterministic 8-dim vectors, no model server needed. */
    @MockitoBean
    EmbeddingModel embeddingModel;

    @BeforeEach
    void stubEmbeddingModel() {
        when(embeddingModel.dimension()).thenReturn(8);
        when(embeddingModel.embedAll(any())).thenAnswer(inv -> {
            @SuppressWarnings("unchecked")
            List<TextSegment> segments = inv.getArgument(0);
            return Response.from(segments.stream()
                    .map(segment -> deterministicEmbedding(segment.text()))
                    .toList());
        });
        when(embeddingModel.embed(anyString())).thenAnswer(inv ->
                Response.from(deterministicEmbedding(inv.getArgument(0))));
    }

    private static final String VB_SOURCE = """
            Imports System

            Public Class CustomerService
                Private counter As Integer

                ''' <summary>
                ''' Loads a customer.
                ''' </summary>
                Public Function LoadCustomer(id As Integer) As String
                    Dim secretSql = "SELECT * FROM CUSTOMER"
                    Return id.ToString()
                End Function

                Private Sub ResetCounter()
                    counter = 0
                End Sub
            End Class
            """;

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void paths(DynamicPropertyRegistry registry) {
        registry.add("prjxp.hub.import-dir", () -> tempDir.resolve("import").toString());
        registry.add("prjxp.hub.projects-root", () -> tempDir.resolve("projects").toString());
        registry.add("prjxp.hub.live-jsonl-dir", () -> tempDir.resolve("chunks").toString());
        registry.add("prjxp.embeddingStoreLucene.indexPath", () -> tempDir.resolve("index").toString());
        registry.add("prjxp.language-packs.dir",
                () -> System.getProperty("prjxp.visualbasic.e2e.pluginDir", "build/language-packs"));
    }

    @Autowired
    HubProjectRegistry registry;

    @Autowired
    PipelineOrchestrator orchestrator;

    @Autowired
    VectorSearchService vectorSearch;

    @Autowired
    GrepSearchService grepSearch;

    @Autowired
    ReaderService readerService;

    @Autowired
    FileViewRegistry fileViewRegistry;

    @Autowired
    LanguagePackRegistry languagePackRegistry;

    @Test
    void visualBasicPluginPackIsLoadedAndRegistered() {
        assertThat(languagePackRegistry.mimeByLanguage())
                .as("the plugin pack must be visible in the host registry")
                .containsEntry("visualbasic", "text/x-visual-basic-code");
    }

    @Test
    void visualBasicProjectEndToEnd() throws Exception {
        // 1. Fixture project: VB source + a whitelist that admits .vb files
        Path projectDir = Files.createDirectories(tempDir.resolve("projects").resolve("visualbasic-demo"));
        Files.writeString(projectDir.resolve("prjxp.yaml"), "chunoWhiteList: vb\n");
        Path vbFile = projectDir.resolve("CustomerService.vb");
        Files.writeString(vbFile, VB_SOURCE);

        // 2. Register + run the full pipeline (chunk → embed → swap)
        registry.registerProject("visualbasic-demo", projectDir);
        orchestrator.enqueue("visualbasic-demo");
        awaitStatus("visualbasic-demo", ProjectStatus.READY);

        // 3. Chunking: the plugin chunker produced VB chunks in the JSONL
        Path jsonl = projectDir.resolve("px-chunks.jsonl");
        assertThat(Files.exists(jsonl)).as("chunk JSONL").isTrue();
        String jsonlContent = Files.readString(jsonl);
        assertThat(jsonlContent).contains("text/x-visual-basic-code");
        assertThat(jsonlContent).contains("visualbasic_code_section");
        assertThat(jsonlContent).contains("CustomerService");

        // 4. Vector search finds VB chunks (deterministic mock: the query is the
        // LoadCustomer doc's text, so that chunk must rank first)
        List<SearchHit> hits = vectorSearch.search("Loads a customer.", "visualbasic-demo", null, 5);
        assertThat(hits).as("vector search hits").isNotEmpty();
        assertThat(hits.get(0).metadata()).containsKey("visualbasic_code_section");
        assertThat(hits.get(0).snippet()).satisfiesAnyOf(
                snippet -> assertThat(snippet).contains("Loads a customer"),
                snippet -> assertThat(snippet).contains("LoadCustomer"));

        // 5. Grep search with the plugin-provided language filter (visualbasic → MIME)
        List<SearchHit> grepHits = grepSearch.search("SELECT", "visualbasic-demo", "visualbasic", 5);
        assertThat(grepHits).as("grep hits").isNotEmpty();

        // 6. readFile: the plugin FileViewProvider splices the full VB file back together
        FileView view = readerService.read(vbFile.toAbsolutePath().toString(), "visualbasic-demo", null, null);
        assertThat(view.content()).as("readFile content").contains("Public Function LoadCustomer");
        assertThat(view.content()).as("readFile content").contains("Return id.ToString()");
        assertThat(fileViewRegistry.forMime("text/x-visual-basic-code").language())
                .as("the plugin FileViewProvider must be registered for the VB MIME")
                .isEqualTo("visualbasic");
    }

    private void awaitStatus(String name, ProjectStatus expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30_000;
        ProjectStatus actual = null;
        while (System.currentTimeMillis() < deadline) {
            var entry = registry.entry(name);
            if (entry.isPresent()) {
                actual = entry.get().getStatus();
                if (actual == expected) {
                    return;
                }
            }
            Thread.sleep(50);
        }
        assertThat(actual).as("lifecycle status of '%s' (error: %s)", name,
                registry.entry(name).map(e -> e.getLastError()).orElse("n/a")).isEqualTo(expected);
    }

    /**
     * Deterministic 8-dim unit vector: character-frequency buckets
     * (charCode % 8). A query that is a substring of a chunk's text
     * yields a vector close to that chunk's vector (cosine ≈ 1).
     */
    private static Embedding deterministicEmbedding(String text) {
        float[] v = new float[8];
        for (int i = 0; i < text.length(); i++) {
            v[text.charAt(i) % 8] += 1f;
        }
        float norm = 0f;
        for (float f : v) {
            norm += f * f;
        }
        norm = (float) Math.sqrt(norm);
        if (norm > 0f) {
            for (int i = 0; i < 8; i++) {
                v[i] /= norm;
            }
        }
        return Embedding.from(v);
    }
}
