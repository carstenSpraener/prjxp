package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lptypescript.graph.TypeScriptCodeGraphBuilder;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Plugin-side end-to-end test of the TypeScript code graph: the pack exposes the builder,
 * the builder produces nodes and all edge kinds from the {@code ts/graph/**} fixtures, the
 * chunker's {@code graph_node} stamping is byte-identical to the chunk id (and a graph node),
 * and the ranking service leaves chunks without a {@code leiden_weight} untouched.
 *
 * <p>Plain JUnit (no Spring): the plugin is a standalone build that only depends on
 * {@code prjxp-common}.
 */
class TypeScriptCodeGraphE2ETest {

    private static final Set<EdgeType> ALL_EDGE_KINDS = Set.of(
            EdgeType.CONTAINS, EdgeType.EXTENDS, EdgeType.IMPLEMENTS, EdgeType.FIELD,
            EdgeType.PARAM, EdgeType.RETURN, EdgeType.GENERIC_ARG, EdgeType.CALL);

    /** The {@code src/test/resources/ts} directory. */
    private static Path tsRoot() throws URISyntaxException {
        return Path.of(TypeScriptCodeGraphE2ETest.class.getResource("/ts").toURI());
    }

    /** All {@code .ts} files under {@code root} (recursive), sorted for determinism. */
    private static List<File> tsFiles(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().endsWith(".ts"))
                    .sorted(Comparator.comparing(Path::toString))
                    .map(Path::toFile)
                    .toList();
        }
    }

    // ------------------------------------------------------------------
    // 1. The pack exposes the code graph builder
    // ------------------------------------------------------------------

    @Test
    void packExposesTheCodeGraphBuilder() {
        TypeScriptLanguagePack pack = new TypeScriptLanguagePack();

        assertThat(pack.codeGraph()).isPresent();
        assertThat(pack.codeGraph().orElseThrow()).isInstanceOf(TypeScriptCodeGraphBuilder.class);
    }

    // ------------------------------------------------------------------
    // 2. The builder produces nodes and all edge kinds from ts/graph/**
    // ------------------------------------------------------------------

    @Test
    void builderProducesNodesAndEdges() throws Exception {
        Path root = tsRoot();
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(root);
        for (File f : tsFiles(root.resolve("graph"))) {
            builder.process(f);
        }

        CodeGraph graph = builder.build();
        Map<String, GraphNode> byId = graph.nodeById();

        // Type + method nodes of the calculator fixture (merged across nodes/ and calls/)
        assertThat(byId).containsKeys("calculator.Calculator", "calculator.Calculator.add");
        assertThat(byId.get("calculator.Calculator").isMethod()).isFalse();
        assertThat(byId.get("calculator.Calculator.add").isMethod()).isTrue();

        // An interface node is present (base.Shape in edges/base.ts)
        assertThat(byId.get("base.Shape")).as("interface node base.Shape").isNotNull();

        // Every edge kind of the phase is produced
        Set<EdgeType> kinds = graph.edges().stream().map(GraphEdge::type).collect(Collectors.toSet());
        assertThat(kinds).as("edge kinds present: %s", kinds).containsAll(ALL_EDGE_KINDS);
    }

    // ------------------------------------------------------------------
    // 3. graph_node == chunk id for every classFrame/method chunk, and it is a graph node;
    //    imports/methodDoc carry no graph_node
    // ------------------------------------------------------------------

    @Test
    void chunkGraphNodeEqualsChunkId() throws Exception {
        Path root = tsRoot();
        List<File> files = tsFiles(root);

        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(root);
        for (File f : files) {
            builder.process(f);
        }
        Map<String, GraphNode> nodeById = builder.build().nodeById();

        TypeScriptCodeChunker chunker = new TypeScriptCodeChunker(1300, 100);
        for (File f : files) {
            for (PxChunk chunk : chunker.chunk(f).toList()) {
                String section = chunk.getMetadata().get(TypeScriptCodeChunker.MDKEY_CODESECTION);
                String graphNode = chunk.getMetadata().get(GraphMetadata.GRAPH_NODE);
                if ("classFrame".equals(section) || "method".equals(section)) {
                    assertThat(graphNode)
                            .as("graph_node of %s (%s)", chunk.getId(), f.getName())
                            .isEqualTo(chunk.getId());
                    assertThat(nodeById)
                            .as("chunk id %s of %s must be a graph node", chunk.getId(), f.getName())
                            .containsKey(chunk.getId());
                } else if ("imports".equals(section) || "methodDoc".equals(section)) {
                    assertThat(graphNode)
                            .as("no graph_node for %s (%s)", chunk.getId(), f.getName())
                            .isNull();
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // 4. A method chunk without a leiden_weight keeps exactly the old base rank
    // ------------------------------------------------------------------

    @Test
    void chunksWithoutGraphNodeStayUnchanged() {
        TypeScriptRankingService service = new TypeScriptRankingService();
        String content = "some method body";
        PxChunk method = PxChunk.create(c -> {
            c.setId("Foo.bar");
            c.setContent(content);
            c.getMetadata().put("typescript_code_section", "method");
            // deliberately no graph_node / leiden_weight
        });

        assertThat(service.rank(method)).isEqualTo(10.0 * content.length());
    }
}
