package de.spraener.prjxp.chuno;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import de.spraener.prjxp.chuno.code.CodeGraphCoordinator;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphNode;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 05 (Host wiring): end-to-end test with the REAL lp-typescript plugin JAR proving the
 * whole graph chain: the plugin chunker stamps {@code graph_node}, the host maps chunk → node,
 * weights the graph (Leiden) and stamps {@code leiden_cluster_id}/{@code leiden_weight} on the
 * type chunks, and the weighted graph carries the TS {@code CALL} edges.
 *
 * <p>The plugin JAR is staged by the {@code stageLpTypescriptPlugin} Gradle task and passed in
 * via the {@code prjxp.typescript.e2e.pluginDir} system property; only this test points
 * {@code prjxp.language-packs.dir} at it.
 *
 * <p>The fixture is a two-file project: {@code calculator.ts} (a class with a method) and
 * {@code app.ts} (which imports and calls the calculator). The {@code app} class's {@code run}
 * method both constructs a {@code Calculator} and calls {@code add} on it, so the weighted graph
 * must carry a {@code CALL} edge from {@code app.App.run} into the calculator.
 */
// "test" profile: disables the chunoRun CLI runner (it would chunk the working directory)
@SpringBootTest
@ActiveProfiles("test")
class TypeScriptGraphEndToEndTest {

    private static final String TS_MIME = "text/x-typescript-code";

    // The method body is on its own lines: the structure scanner's METHOD_PATTERN requires the
    // signature line to end with '{', so a single-line body ({ return a + b; }) would not be
    // detected as a member and the calculator.Calculator.add node (and the CALL edge into it)
    // would be missing. Multi-line is the common, detected form.
    private static final String CALCULATOR_SOURCE = """
            export class Calculator {
              add(a: number, b: number): number {
                return a + b;
              }
            }
            """;

    private static final String APP_SOURCE = """
            import { Calculator } from './calculator';
            export class App {
              run(): number {
                const c = new Calculator();
                return c.add(1, 2);
              }
            }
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
    CodeGraphCoordinator codeGraphCoordinator;

    /** Writes the two-file TS fixture project (with a cross-file CALL) and returns its directory. */
    private Path writeFixtureProject(String name) throws Exception {
        Path projectDir = Files.createDirectories(tempDir.resolve(name));
        Files.writeString(projectDir.resolve("calculator.ts"), CALCULATOR_SOURCE);
        Files.writeString(projectDir.resolve("app.ts"), APP_SOURCE);
        return projectDir;
    }

    private ProjectDefinition definition(String name, Path projectDir, Path jsonlFile, Path graphFile) {
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName(name);
        pd.setRootDir(projectDir.toString());
        pd.setJsonlFile(jsonlFile.toString());
        pd.setGraphFile(graphFile.toString());   // explicit, deterministic
        pd.setChunoWhiteList("ts");
        return pd;
    }

    @Test
    void typescriptProjectProducesAGraph() throws Exception {
        Path projectDir = writeFixtureProject("typescript-graph-demo");
        Path jsonlFile = tempDir.resolve("typescript-graph-demo-chunks.jsonl");
        Path graphFile = tempDir.resolve("typescript-graph-demo.graph.json");

        chunkProcess.executeForProject(definition("typescript-graph-demo", projectDir, jsonlFile, graphFile));

        // 1. The JSONL carries the graph metadata keys.
        assertThat(Files.exists(jsonlFile)).as("chunk JSONL").isTrue();
        String jsonl = Files.readString(jsonlFile);
        assertThat(jsonl).as("the host must stamp graph_node").contains("graph_node");
        assertThat(jsonl).as("the host must stamp leiden_cluster_id").contains("leiden_cluster_id");
        assertThat(jsonl).as("the host must stamp leiden_weight").contains("leiden_weight");

        // 4. The weighted graph carries the TS nodes and a CALL edge from app.App.run into the calculator.
        CodeGraph graph = codeGraphCoordinator.weightedGraph().orElseThrow();
        assertThat(graph.nodeById())
                .as("the weighted graph must contain the TS nodes")
                .containsKeys("calculator.Calculator", "calculator.Calculator.add", "app.App", "app.App.run");
        assertThat(graph.edges())
                .as("the weighted graph must contain a CALL edge from app.App.run into the calculator")
                .anyMatch(edge -> edge.type() == EdgeType.CALL
                        && "app.App.run".equals(edge.source())
                        && ("calculator.Calculator.add".equals(edge.target())
                            || "calculator.Calculator".equals(edge.target())));

        // 3. At least one type (classFrame) chunk carries a Leiden rating.
        assertThat(parseTsChunks(jsonl))
                .filteredOn(r -> "classFrame".equals(r.section()))
                .as("a classFrame chunk must carry leiden_cluster_id and a parseable leiden_weight")
                .anyMatch(r -> r.clusterId() != null && !r.clusterId().isBlank()
                        && r.weight() != null && isParseableDouble(r.weight()));

        // 5. The graph artifact exists and contains the TS type node.
        assertThat(Files.exists(graphFile)).as("graph artifact").isTrue();
        assertThat(Files.readString(graphFile)).as("graph artifact content").contains("calculator.Calculator");
    }

    @Test
    void chunkGraphNodeMatchesChunkIdAndImportsHaveNone() throws Exception {
        Path projectDir = writeFixtureProject("typescript-graph-id-demo");
        Path jsonlFile = tempDir.resolve("typescript-graph-id-demo-chunks.jsonl");
        Path graphFile = tempDir.resolve("typescript-graph-id-demo.graph.json");

        chunkProcess.executeForProject(definition("typescript-graph-id-demo", projectDir, jsonlFile, graphFile));

        String jsonl = Files.readString(jsonlFile);
        List<ChunkRecord> tsChunks = parseTsChunks(jsonl);
        Map<String, GraphNode> nodeById = codeGraphCoordinator.weightedGraph().orElseThrow().nodeById();

        // 2. Every classFrame/method chunk: graph_node == id, and the id is a node of the weighted graph.
        assertThat(tsChunks)
                .filteredOn(r -> "classFrame".equals(r.section()) || "method".equals(r.section()))
                .as("the fixture must yield classFrame and method chunks")
                .isNotEmpty()
                .allSatisfy(r -> {
                    assertThat(r.graphNode()).as("graph_node of %s", r.id()).isEqualTo(r.id());
                    assertThat(nodeById).as("chunk id %s must be a graph node", r.id()).containsKey(r.id());
                });

        // 6. Import chunks carry no graph_node.
        assertThat(tsChunks)
                .filteredOn(r -> "imports".equals(r.section()))
                .as("the fixture must yield an import chunk")
                .isNotEmpty()
                .allSatisfy(r -> assertThat(r.graphNode())
                        .as("no graph_node for import chunk %s", r.id()).isNull());
    }

    /** A parsed TS chunk: the id plus the graph-related metadata keys (null when absent). */
    private record ChunkRecord(String id, String mime, String section,
                               String graphNode, String clusterId, String weight) {
    }

    /** Parses the JSONL and returns the records of all chunks whose mimeType is the TS code MIME. */
    private List<ChunkRecord> parseTsChunks(String jsonl) throws Exception {
        JsonMapper mapper = new JsonMapper();
        return jsonl.lines()
                .filter(line -> !line.isBlank())
                .map(line -> {
                    try {
                        JsonNode node = mapper.readTree(line);
                        JsonNode meta = node.path("metadata");
                        return new ChunkRecord(
                                node.path("id").asText(null),
                                node.path("mimeType").asText(null),
                                meta.path("typescript_code_section").asText(null),
                                meta.path("graph_node").asText(null),
                                meta.path("leiden_cluster_id").asText(null),
                                meta.path("leiden_weight").asText(null));
                    } catch (Exception e) {
                        throw new IllegalStateException("Could not parse JSONL line: " + line, e);
                    }
                })
                .filter(r -> TS_MIME.equals(r.mime()))
                .toList();
    }

    private static boolean isParseableDouble(String value) {
        try {
            Double.parseDouble(value);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
