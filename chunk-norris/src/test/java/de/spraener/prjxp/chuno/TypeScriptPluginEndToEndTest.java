package de.spraener.prjxp.chuno;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.chuno.language.LanguagePackBroker;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 05 (Host wiring): end-to-end test with the REAL lp-typescript plugin JAR.
 *
 * <p>The full chunk-norris context (real {@link ChunkProcess}, real
 * {@link ChunkerFactory} → {@link LanguagePackBroker} → plugin packs) chunks a
 * TypeScript fixture project; the plugin chunker (loaded via its own class loader
 * from the staged plugin JAR) must produce TS chunks in the JSONL output.
 *
 * <p>The plugin JAR is staged by the {@code stageLpTypescriptPlugin} Gradle task
 * (see build.gradle) and passed in via the {@code prjxp.typescript.e2e.pluginDir}
 * system property; only this test points {@code prjxp.language-packs.dir} at it.
 *
 * <p>The host no longer ships a built-in TypeScript pack, so the {@code ts}
 * whitelist can only be satisfied by the plugin — the E2E output proves the
 * routing end to end.
 */
// "test" profile: disables the chunoRun CLI runner (it would chunk the working directory)
@SpringBootTest
@ActiveProfiles("test")
class TypeScriptPluginEndToEndTest {

    private static final String TS_MIME = "text/x-typescript-code";

    /**
     * The frozen chunk-id contract of the fixture. {@code calculator.ts} yields a
     * class frame plus one method; {@code main.ts} (which imports and calls the
     * calculator) yields a single import chunk. IDs are basename-based and are not
     * rebased onto the project path (they do not start with the file name).
     */
    private static final Set<String> FROZEN_TS_CHUNK_IDS = Set.of(
            "calculator.Calculator",
            "calculator.Calculator.add",
            "main.imports"
    );

    private static final String CALCULATOR_SOURCE = """
            export class Calculator {
              add(a: number, b: number): number {
                return a + b;
              }
            }
            """;

    private static final String MAIN_SOURCE = """
            import { Calculator } from './calculator';
            const c = new Calculator();
            console.log(c.add(1, 2));
            """;

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void pluginDirProperty(DynamicPropertyRegistry registry) {
        registry.add("prjxp.language-packs.dir",
                () -> System.getProperty("prjxp.typescript.e2e.pluginDir", "build/language-packs"));
    }

    @Autowired
    ChunkProcess chunkProcess;

    @Autowired
    LanguagePackRegistry languagePackRegistry;

    @Autowired
    LanguagePackBroker languagePackBroker;

    @Test
    void typescriptPluginPackIsLoadedAndRegistered() {
        assertThat(languagePackRegistry.mimeByLanguage())
                .as("the plugin pack must be visible in the host registry")
                .containsEntry("typescript", TS_MIME);
        assertThat(languagePackBroker.findPxChunkers(new File("Calculator.ts")).count())
                .as("the broker must resolve the plugin chunker for .ts files")
                .isEqualTo(1);
    }

    @Test
    void typescriptProjectIsChunkedToJsonl() throws Exception {
        // Fixture project: two TS files (one imports + calls the other) + a whitelist that admits .ts
        Path projectDir = Files.createDirectories(tempDir.resolve("typescript-demo"));
        Files.writeString(projectDir.resolve("calculator.ts"), CALCULATOR_SOURCE);
        Files.writeString(projectDir.resolve("main.ts"), MAIN_SOURCE);
        Path jsonlFile = tempDir.resolve("typescript-demo-chunks.jsonl");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("typescript-demo");
        pd.setRootDir(projectDir.toString());
        pd.setJsonlFile(jsonlFile.toString());
        pd.setChunoWhiteList("ts");

        chunkProcess.executeForProject(pd);

        assertThat(Files.exists(jsonlFile)).as("chunk JSONL").isTrue();
        String jsonl = Files.readString(jsonlFile);
        assertThat(jsonl).contains(TS_MIME);
        assertThat(jsonl).contains("typescript_code_section");
        assertThat(jsonl).contains("classFrame");
        assertThat(jsonl).contains("method");
        assertThat(jsonl).contains("imports");

        // The ts whitelist routed the files to the plugin pack: the TS chunks are exactly the frozen list.
        // (Filtered by MIME so unrelated post-walk chunks — e.g. stale Java dependency chunks from a
        // shared context — can never break the frozen contract.)
        List<String> tsIds = parseChunkIds(jsonl, TS_MIME);
        assertThat(tsIds)
                .as("the frozen TypeScript chunk-id list")
                .containsExactlyInAnyOrderElementsOf(FROZEN_TS_CHUNK_IDS);
    }

    /** Parses the JSONL and returns the ids of all chunks whose mimeType equals {@code mime}. */
    private List<String> parseChunkIds(String jsonl, String mime) throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        return jsonl.lines()
                .filter(line -> !line.isBlank())
                .map(line -> {
                    try {
                        JsonNode node = mapper.readTree(line);
                        return node;
                    } catch (Exception e) {
                        throw new IllegalStateException("Could not parse JSONL line: " + line, e);
                    }
                })
                .filter(node -> mime.equals(node.path("mimeType").asText()))
                .map(node -> node.path("id").asText())
                .toList();
    }
}
