package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lpvisualbasic.graph.VisualBasicCodeGraphBuilder;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plugin-level end-to-end test (no Spring). Drives the real
 * {@link VisualBasicCodeGraphBuilder} + {@link VisualBasicCodeChunker} over the
 * {@code fixtures/vb-graph/} project and proves the byte-identity contract: the chunker's
 * {@code graph_node} metadata equals the builder's node id and the chunk id, and only the
 * {@code classFrame}/{@code method} sections are stamped.
 */
class VisualBasicCodeGraphE2ETest {

    private static final Path ROOT = Paths.get("src", "test", "resources", "fixtures", "vb-graph");

    private static final Set<String> VBA_ENDINGS = Set.of(".bas", ".cls", ".frm");

    /** All Visual Basic files of the fixture project, sorted for determinism. */
    private static List<File> allVbFiles(Path root) throws Exception {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> {
                        String name = p.toString().toLowerCase(java.util.Locale.ROOT);
                        return name.endsWith(".vb") || name.endsWith(".bas")
                                || name.endsWith(".cls") || name.endsWith(".frm");
                    })
                    .sorted()
                    .map(Path::toFile)
                    .toList();
        }
    }

    private static CodeGraph buildFullGraph() throws Exception {
        VisualBasicCodeGraphBuilder builder = new VisualBasicCodeGraphBuilder();
        builder.beginRun(ROOT);
        for (File file : allVbFiles(ROOT)) {
            builder.process(file);
        }
        return builder.build();
    }

    private static List<String> edgesOf(CodeGraph graph, EdgeType type) {
        return graph.edges().stream()
                .filter(e -> e.type() == type)
                .map(e -> e.source() + " -> " + e.target())
                .toList();
    }

    @Test
    void packExposesTheCodeGraphBuilder() {
        VisualBasicLanguagePack pack = new VisualBasicLanguagePack();
        assertThat(pack.codeGraph())
                .as("the pack must expose the VB code-graph builder")
                .isPresent()
                .hasValueSatisfying(b -> assertThat(b).isInstanceOf(VisualBasicCodeGraphBuilder.class));
    }

    @Test
    void builderProducesNodesAndEdges() throws Exception {
        CodeGraph graph = buildFullGraph();

        assertThat(graph.nodeById())
                .containsKeys(
                        "CustomerService.CustomerService",
                        "CustomerService.CustomerService.LoadCustomer",
                        "CustomerService.CustomerService.ResetCounter",
                        "BaseService.BaseService",
                        "BaseService.BaseService.Log");

        assertThat(edgesOf(graph, EdgeType.EXTENDS)).isNotEmpty();
        assertThat(edgesOf(graph, EdgeType.IMPLEMENTS)).isNotEmpty();
        assertThat(edgesOf(graph, EdgeType.FIELD)).isNotEmpty();
        assertThat(edgesOf(graph, EdgeType.PARAM)).isNotEmpty();
        assertThat(edgesOf(graph, EdgeType.RETURN)).isNotEmpty();
        assertThat(edgesOf(graph, EdgeType.CONTAINS)).isNotEmpty();
        assertThat(edgesOf(graph, EdgeType.CALL)).isNotEmpty();
    }

    @Test
    void chunkGraphNodeEqualsChunkId() throws Exception {
        Set<String> nodeIds = buildFullGraph().nodeById().keySet();

        VisualBasicCodeChunker chunker = new VisualBasicCodeChunker();
        int stamped = 0;
        for (File file : allVbFiles(ROOT)) {
            for (PxChunk chunk : chunker.chunk(file).toList()) {
                String section = chunk.getMetadata().get(VisualBasicCodeChunker.MDKEY_CODESECTION);
                String graphNode = chunk.getMetadata().get(GraphMetadata.GRAPH_NODE);
                boolean nodeSection = VisualBasicCodeSection.CLASS_FRAME.getName().equals(section)
                        || VisualBasicCodeSection.METHOD.getName().equals(section);

                if (nodeSection) {
                    stamped++;
                    assertThat(graphNode)
                            .as("graph_node of %s (%s)", file.getName(), section)
                            .isEqualTo(chunk.getId());
                    assertThat(nodeIds)
                            .as("graph_node '%s' must be a node id", graphNode)
                            .contains(graphNode);
                } else {
                    // imports / methodDoc / unknown: never stamped
                    assertThat(graphNode)
                            .as("section '%s' of %s must not carry graph_node", section, file.getName())
                            .isNull();
                }
            }
        }
        assertThat(stamped)
                .as("the fixture project must yield stamped classFrame/method chunks")
                .isGreaterThan(0);
    }

    @Test
    void vbaFixturesProduceNodesAndCalls() throws Exception {
        CodeGraph graph = buildFullGraph();

        // The VBA-style fixtures (.bas/.cls/.frm) contribute type/member nodes.
        assertThat(graph.nodeById())
                .containsKeys("LegacyModule", "LegacyClass.LegacyClass", "LegacyForm");
        assertThat(graph.nodes())
                .anyMatch(node -> VBA_ENDINGS.stream()
                        .anyMatch(ending -> node.file() != null && node.file().toLowerCase(java.util.Locale.ROOT).endsWith(ending)));

        // And the fixture project resolves at least one CALL edge.
        assertThat(edgesOf(graph, EdgeType.CALL)).isNotEmpty();
    }
}
