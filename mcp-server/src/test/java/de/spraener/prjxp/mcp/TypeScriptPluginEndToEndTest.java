package de.spraener.prjxp.mcp;

import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.FileView;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.gldrtrvr.RetrieverRegistry;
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
 * Phase 05 (Host wiring): end-to-end test with the REAL lp-typescript plugin JAR.
 *
 * <p>The full hub context (real {@link PipelineOrchestrator}, real Lucene index,
 * real search services) runs a TypeScript fixture project through the complete
 * pipeline: plugin chunker (loaded via its own class loader from the staged
 * plugin JAR) → chunk JSONL → embedding (deterministic mock) → index swap.
 * Afterwards the plugin's {@code FileViewProvider} must splice the full file back
 * together (readFile) and the plugin's retriever must be part of the retrieval
 * path. No LLM calls: the embedding model is a deterministic mock.
 *
 * <p>The plugin JAR is staged by the {@code stageLpTypescriptPlugin} Gradle task
 * (see build.gradle) and passed in via the {@code prjxp.typescript.e2e.pluginDir}
 * system property; only this test points {@code prjxp.language-packs.dir} at it.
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
class TypeScriptPluginEndToEndTest {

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

    private static final String TS_MIME = "text/x-typescript-code";

    private static final String CALCULATOR_SOURCE = """
            export class Calculator {
              add(a: number, b: number): number {
                return a + b;
              }
            }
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
                () -> System.getProperty("prjxp.typescript.e2e.pluginDir", "build/language-packs"));
    }

    @Autowired
    HubProjectRegistry registry;

    @Autowired
    PipelineOrchestrator orchestrator;

    @Autowired
    ReaderService readerService;

    @Autowired
    FileViewRegistry fileViewRegistry;

    @Autowired
    LanguagePackRegistry languagePackRegistry;

    @Autowired
    RetrieverRegistry retrieverRegistry;

    @Test
    void typescriptPluginPackIsLoadedAndRegistered() {
        assertThat(languagePackRegistry.mimeByLanguage())
                .as("the plugin pack must be visible in the host registry")
                .containsEntry("typescript", TS_MIME);
        assertThat(retrieverRegistry.all())
                .as("the plugin's retriever must be part of the retrieval path")
                .anyMatch(r -> r.getClass().getName().contains("TypeScriptRetriever"));
    }

    @Test
    void typescriptProjectEndToEnd() throws Exception {
        // 1. Fixture project: TS source + a whitelist that admits .ts files
        Path projectDir = Files.createDirectories(tempDir.resolve("projects").resolve("typescript-demo"));
        Files.writeString(projectDir.resolve("prjxp.yaml"), "chunoWhiteList: ts\n");
        Path tsFile = projectDir.resolve("calculator.ts");
        Files.writeString(tsFile, CALCULATOR_SOURCE);

        // 2. Register + run the full pipeline (chunk → embed → swap)
        registry.registerProject("typescript-demo", projectDir);
        orchestrator.enqueue("typescript-demo");
        awaitStatus("typescript-demo", ProjectStatus.READY);

        // 3. Chunking: the plugin chunker produced TS chunks in the JSONL
        Path jsonl = projectDir.resolve("px-chunks.jsonl");
        assertThat(Files.exists(jsonl)).as("chunk JSONL").isTrue();
        String jsonlContent = Files.readString(jsonl);
        assertThat(jsonlContent).contains(TS_MIME);
        assertThat(jsonlContent).contains("typescript_code_section");
        assertThat(jsonlContent).contains("Calculator");

        // 4. readFile: the plugin FileViewProvider splices the full TS file back together
        FileView view = readerService.read(tsFile.toAbsolutePath().toString(), "typescript-demo", null, null);
        assertThat(view.content()).as("readFile content").contains("class Calculator");
        assertThat(view.content()).as("readFile content").contains("return a + b;");

        // 5. The plugin FileViewProvider is registered for the TS MIME
        FileViewProvider provider = fileViewRegistry.forMime(TS_MIME);
        assertThat(provider.language())
                .as("the plugin FileViewProvider must be registered for the TS MIME")
                .isEqualTo("typescript");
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
