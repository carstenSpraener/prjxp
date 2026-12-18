package de.spraener.prjxp.chuno;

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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 05 (Host wiring): end-to-end test with the REAL lp-visualbasic plugin JAR.
 *
 * <p>The full chunk-norris context (real {@link ChunkProcess}, real
 * {@link ChunkerFactory} → {@link LanguagePackBroker} → plugin packs) chunks a
 * Visual Basic fixture project; the plugin chunker (loaded via its own class loader
 * from the staged plugin JAR) must produce VB chunks in the JSONL output.
 *
 * <p>The plugin JAR is staged by the {@code stageLpVisualbasicPlugin} Gradle task
 * (see build.gradle) and passed in via the {@code prjxp.visualbasic.e2e.pluginDir}
 * system property; only this test points {@code prjxp.language-packs.dir} at it.
 *
 * <p>While the built-in VB classes still exist (deleted in Phase 06), the plugin
 * pack wins over the built-in pack for language {@code visualbasic}; the registry
 * logs a warning. This test does not depend on the absence of the built-ins.
 */
// "test" profile: disables the chunoRun CLI runner (it would chunk the working directory)
@SpringBootTest
@ActiveProfiles("test")
class VisualBasicPluginEndToEndTest {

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
    static void pluginDirProperty(DynamicPropertyRegistry registry) {
        registry.add("prjxp.language-packs.dir",
                () -> System.getProperty("prjxp.visualbasic.e2e.pluginDir", "build/language-packs"));
    }

    @Autowired
    ChunkProcess chunkProcess;

    @Autowired
    LanguagePackRegistry languagePackRegistry;

    @Autowired
    LanguagePackBroker languagePackBroker;

    @Test
    void visualBasicPluginPackIsLoadedAndRegistered() {
        assertThat(languagePackRegistry.mimeByLanguage())
                .as("the plugin pack must be visible in the host registry")
                .containsEntry("visualbasic", "text/x-visual-basic-code");
        assertThat(languagePackBroker.findPxChunkers(new File("CustomerService.vb")).count())
                .as("the broker must resolve the plugin chunker for .vb files")
                .isEqualTo(1);
    }

    @Test
    void visualBasicProjectIsChunkedToJsonl() throws Exception {
        // Fixture project: VB source + a whitelist that admits .vb files
        Path projectDir = Files.createDirectories(tempDir.resolve("visualbasic-demo"));
        Files.writeString(projectDir.resolve("CustomerService.vb"), VB_SOURCE);
        Path jsonlFile = tempDir.resolve("visualbasic-demo-chunks.jsonl");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("visualbasic-demo");
        pd.setRootDir(projectDir.toString());
        pd.setJsonlFile(jsonlFile.toString());
        pd.setChunoWhiteList("vb");

        chunkProcess.executeForProject(pd);

        assertThat(Files.exists(jsonlFile)).as("chunk JSONL").isTrue();
        String jsonl = Files.readString(jsonlFile);
        assertThat(jsonl).contains("text/x-visual-basic-code");
        assertThat(jsonl).contains("visualbasic_code_section");
        assertThat(jsonl).contains("CustomerService");
        assertThat(jsonl).contains("classFrame");
        assertThat(jsonl).contains("methodDoc");
        assertThat(jsonl).contains("\"imports\"");
        assertThat(jsonl).contains("CustomerService.imports");
        assertThat(jsonl).contains("CustomerService.CustomerService.LoadCustomer");
        assertThat(jsonl).contains("CustomerService.CustomerService.LoadCustomer.doc");
    }
}
