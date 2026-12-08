package de.spraener.prjxp.chuno;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import de.spraener.prjxp.chuno.code.CodeGraphCoordinator;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 05 (Host wiring): end-to-end test with the REAL lp-visualbasic plugin JAR proving the
 * whole graph chain: the plugin chunker stamps {@code graph_node}, the host maps chunk → node,
 * weights the graph (Leiden) and stamps {@code leiden_cluster_id}/{@code leiden_weight}, and the
 * weighted graph carries the VB {@code CALL} edges.
 *
 * <p>The plugin JAR is staged by the {@code stageLpVisualbasicPlugin} Gradle task and passed in
 * via the {@code prjxp.visualbasic.e2e.pluginDir} system property; only this test points
 * {@code prjxp.language-packs.dir} at it.
 */
// "test" profile: disables the chunoRun CLI runner (it would chunk the working directory)
@SpringBootTest
@ActiveProfiles("test")
class VisualBasicGraphEndToEndTest {

    private static final String BASE_SERVICE = """
            Public Class BaseService
                Protected Sub Log(msg As String)
                End Sub
            End Class
            """;

    private static final String CUSTOMER = """
            Public Class Customer
                Public Name As String

                Public Function Greet(other As Customer) As String
                    Return Name
                End Function
            End Class
            """;

    private static final String CUSTOMER_SERVICE = """
            Class CustomerService
                Inherits BaseService

                Private cache As BaseService

                Function LoadCustomer(id As Integer) As String
                    cache.Log("x")
                    Return "customer"
                End Function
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
    CodeGraphCoordinator codeGraphCoordinator;

    /** Writes the three-file VB fixture project (with a CALL) and returns its directory. */
    private Path writeFixtureProject(String name) throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve(name));
        Files.writeString(projectDir.resolve("BaseService.vb"), BASE_SERVICE);
        Files.writeString(projectDir.resolve("Customer.vb"), CUSTOMER);
        Files.writeString(projectDir.resolve("CustomerService.vb"), CUSTOMER_SERVICE);
        return projectDir;
    }

    private ProjectDefinition definition(String name, Path projectDir, Path jsonlFile) {
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName(name);
        pd.setRootDir(projectDir.toString());
        pd.setJsonlFile(jsonlFile.toString());
        pd.setChunoWhiteList("vb");
        return pd;
    }

    @Test
    void visualBasicProjectProducesAGraph() throws Exception {
        Path projectDir = writeFixtureProject("vb-graph-demo");
        Path jsonlFile = tempDir.resolve("vb-graph-demo-chunks.jsonl");

        chunkProcess.executeForProject(definition("vb-graph-demo", projectDir, jsonlFile));

        assertThat(Files.exists(jsonlFile)).as("chunk JSONL").isTrue();
        String jsonl = Files.readString(jsonlFile);
        assertThat(jsonl).as("the host must stamp graph_node").contains("graph_node");
        assertThat(jsonl).as("the host must stamp leiden_cluster_id").contains("leiden_cluster_id");
        assertThat(jsonl).as("the host must stamp leiden_weight").contains("leiden_weight");

        CodeGraph graph = codeGraphCoordinator.weightedGraph().orElseThrow();
        assertThat(graph.nodeById())
                .as("the weighted graph must contain the VB type node")
                .containsKey("CustomerService.CustomerService");
        assertThat(graph.edges())
                .as("the weighted graph must contain a VB CALL edge")
                .anyMatch(edge -> edge.type() == EdgeType.CALL);
    }

    @Test
    void chunkGraphNodeMatchesChunkId() throws Exception {
        Path projectDir = writeFixtureProject("vb-graph-id-demo");
        Path jsonlFile = tempDir.resolve("vb-graph-id-demo-chunks.jsonl");

        chunkProcess.executeForProject(definition("vb-graph-id-demo", projectDir, jsonlFile));

        JsonMapper mapper = new JsonMapper();
        boolean matched = false;
        for (String line : Files.readAllLines(jsonlFile)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode node = mapper.readTree(line);
            JsonNode metadata = node.get("metadata");
            if (metadata == null || !metadata.has("graph_node")) {
                continue;
            }
            if (metadata.get("graph_node").asText().equals(node.get("id").asText())) {
                matched = true;
                break;
            }
        }
        assertThat(matched)
                .as("at least one JSONL line must have graph_node == id")
                .isTrue();
    }
}
