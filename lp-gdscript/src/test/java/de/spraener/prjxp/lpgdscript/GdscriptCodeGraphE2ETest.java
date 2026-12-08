package de.spraener.prjxp.lpgdscript;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.PxChunk;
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
 * Phase 06: plugin-level end-to-end test (no Spring). Drives the real
 * {@link GdscriptCodeGraphBuilder} + {@link GdscriptCodeChunker} over the
 * {@code fixtures/graph/} project and proves the byte-identity contract:
 * the chunker's {@code graph_node} metadata equals the builder's node id
 * and the chunk id.
 */
class GdscriptCodeGraphE2ETest {

    private static final Path ROOT = Paths.get("src", "test", "resources", "fixtures", "graph");

    /** All .gd files of the fixture project, sorted for determinism. */
    private static List<File> allGdFiles(Path root) throws Exception {
        try (Stream<Path> walk = Files.walk(root)) {
            return walk.filter(p -> p.toString().endsWith(".gd"))
                    .sorted()
                    .map(Path::toFile)
                    .toList();
        }
    }

    private static CodeGraph buildFullGraph() throws Exception {
        GdscriptCodeGraphBuilder builder = new GdscriptCodeGraphBuilder();
        builder.beginRun(ROOT);
        for (File gd : allGdFiles(ROOT)) {
            builder.process(gd);
        }
        return builder.build();
    }

    /** The edges of the given type as {@code "source -> target"} strings. */
    private static List<String> edgesOf(CodeGraph graph, EdgeType type) {
        return graph.edges().stream()
                .filter(e -> e.type() == type)
                .map(e -> e.source() + " -> " + e.target())
                .toList();
    }

    @Test
    void packExposesTheCodeGraphBuilder() {
        GdscriptLanguagePack pack = new GdscriptLanguagePack();
        assertThat(pack.codeGraph())
                .as("the pack must expose the GDScript code-graph builder")
                .isPresent()
                .hasValueSatisfying(b -> assertThat(b).isInstanceOf(GdscriptCodeGraphBuilder.class));
    }

    @Test
    void fullGraphForFixtureProject() throws Exception {
        CodeGraph graph = buildFullGraph();

        // Nodes
        assertThat(graph.nodeById())
                .containsKeys("Player", "Player.move(dir)", "Enemy", "Enemy.hurt(amount)", "GameManager");
        // Structural edges
        assertThat(edgesOf(graph, EdgeType.EXTENDS)).contains("Boss -> Player");
        assertThat(edgesOf(graph, EdgeType.IMPORT)).contains("Boss -> Enemy");
        // CALL edges
        assertThat(edgesOf(graph, EdgeType.CALL))
                .contains("Player.move(dir) -> Player.reset()", "Player.attack() -> Enemy.hurt(amount)");
        // No Engine / no IMPLEMENTS / no ANNOTATION
        assertThat(graph.edges()).noneMatch(e -> e.type() == EdgeType.IMPLEMENTS || e.type() == EdgeType.ANNOTATION);
    }

    @Test
    void graphNodeMatchesNodeIdAndChunkId() throws Exception {
        // The chunker's graph_node must equal the builder's node id (byte-identity contract).
        Set<String> nodeIds = buildFullGraph().nodeById().keySet();

        GdscriptCodeChunker chunker = new GdscriptCodeChunker();
        int stamped = 0;
        for (File gd : allGdFiles(ROOT)) {
            for (PxChunk c : chunker.chunk(gd).toList()) {
                String section = c.getMetadata().get(GdscriptCodeSection.METADATA_KEY);
                String gn = c.getMetadata().get(GraphMetadata.GRAPH_NODE);
                if (gn != null) {
                    stamped++;
                    // For class_name files the ids are global and match directly;
                    // for no-class_name files both are basename-based here (no host rebase in this unit test).
                    assertThat(nodeIds).as("graph_node %s must be a node id", gn).contains(gn);
                    assertThat(c.getId()).as("graph_node must equal the chunk id").isEqualTo(gn);
                }
                // Only the two section kinds that correspond to graph nodes are stamped.
                boolean nodeSection = GdscriptCodeSection.HEADER.getName().equals(section)
                        || GdscriptCodeSection.FUNC.getName().equals(section);
                assertThat(gn != null).as("section '%s' of %s must %scarry graph_node",
                        section, gd.getName(), nodeSection ? "" : "not ").isEqualTo(nodeSection);
            }
        }
        assertThat(stamped).as("the fixture project must yield stamped header/func chunks").isGreaterThan(0);
    }
}
