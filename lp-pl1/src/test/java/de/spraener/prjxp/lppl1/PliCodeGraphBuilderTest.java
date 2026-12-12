package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PliCodeGraphBuilderTest {

    private File write(Path dir, String name, String content) throws IOException {
        File f = dir.resolve(name).toFile();
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);
        return f;
    }

    private static List<GraphEdge> edgesOfType(CodeGraph g, EdgeType type) {
        return g.edges().stream().filter(e -> e.type() == type).toList();
    }

    @Test
    void topLevelAndNested_nodesAndContains(@TempDir Path dir) throws IOException {
        write(dir, "A.pli",
                "A: PROCEDURE;\n" +
                "B: PROCEDURE;\n" +
                "END B;\n" +
                "END A;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        CodeGraph g = uut.build();

        assertThat(g.nodes()).extracting(GraphNode::id).containsExactlyInAnyOrder("A", "A.B");
        assertThat(g.nodeById().get("A").isMethod()).isFalse();
        assertThat(g.nodeById().get("A.B").isMethod()).isTrue();

        List<GraphEdge> contains = edgesOfType(g, EdgeType.CONTAINS);
        assertThat(contains).hasSize(1);
        assertThat(contains.get(0).source()).isEqualTo("A");
        assertThat(contains.get(0).target()).isEqualTo("A.B");
        assertThat(contains.get(0).external()).isFalse();
    }

    @Test
    void callToUniqueName_resolvesInternal(@TempDir Path dir) throws IOException {
        write(dir, "A.pli",
                "A: PROCEDURE;\n" +
                "CALL B;\n" +
                "B: PROCEDURE;\n" +
                "END B;\n" +
                "END A;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        CodeGraph g = uut.build();

        List<GraphEdge> calls = edgesOfType(g, EdgeType.CALL);
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).source()).isEqualTo("A");
        assertThat(calls.get(0).target()).isEqualTo("A.B");
        assertThat(calls.get(0).external()).isFalse();
    }

    @Test
    void callToAmbiguousName_yieldsNoEdge(@TempDir Path dir) throws IOException {
        // DUP is defined twice (top-level in B, nested in C) → ambiguous → no edge
        write(dir, "A.pli", "A: PROCEDURE;\nCALL DUP;\nEND A;\n");
        write(dir, "B.pli", "DUP: PROCEDURE;\nEND DUP;\n");
        write(dir, "C.pli", "C: PROCEDURE;\nDUP: PROCEDURE;\nEND DUP;\nEND C;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        uut.process(dir.resolve("B.pli").toFile());
        uut.process(dir.resolve("C.pli").toFile());
        CodeGraph g = uut.build();

        // the CALL DUP in A must not resolve (two candidates: DUP and C.DUP)
        assertThat(edgesOfType(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void callToUnknownName_yieldsExternalEdge(@TempDir Path dir) throws IOException {
        write(dir, "A.pli", "A: PROCEDURE;\nCALL UNKNOWN;\nEND A;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        CodeGraph g = uut.build();

        List<GraphEdge> calls = edgesOfType(g, EdgeType.CALL);
        assertThat(calls).hasSize(1);
        assertThat(calls.get(0).source()).isEqualTo("A");
        assertThat(calls.get(0).target()).isEqualTo("UNKNOWN");
        assertThat(calls.get(0).external()).isTrue();
    }

    @Test
    void includeInternalWhenFileBaseExists_externalOtherwise(@TempDir Path dir) throws IOException {
        write(dir, "A.pli", "A: PROCEDURE;\n%INCLUDE B;\n%INCLUDE NOPE;\nEND A;\n");
        write(dir, "B.pli", "B: PROCEDURE;\nEND B;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        uut.process(dir.resolve("B.pli").toFile());
        CodeGraph g = uut.build();

        List<GraphEdge> imports = edgesOfType(g, EdgeType.IMPORT);
        assertThat(imports).hasSize(2);
        assertThat(imports.stream().filter(e -> e.target().equals("B"))
                .findFirst().orElseThrow().external()).isFalse();
        assertThat(imports.stream().filter(e -> e.target().equals("NOPE"))
                .findFirst().orElseThrow().external()).isTrue();
    }

    @Test
    void noSelfEdges_noDuplicates(@TempDir Path dir) throws IOException {
        // A calls B twice and contains B: the CALL and CONTAINS are distinct types, but a
        // repeated CALL must dedupe to a single edge
        write(dir, "A.pli",
                "A: PROCEDURE;\n" +
                "CALL B;\n" +
                "CALL B;\n" +
                "B: PROCEDURE;\n" +
                "END B;\n" +
                "END A;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        CodeGraph g = uut.build();

        List<GraphEdge> calls = edgesOfType(g, EdgeType.CALL);
        assertThat(calls).hasSize(1); // deduped
        assertThat(g.edges()).allSatisfy(e ->
                assertThat(e.source()).as("no self-edge").isNotEqualTo(e.target()));
    }

    @Test
    void beginRun_resetsState(@TempDir Path dir) throws IOException {
        write(dir, "A.pli", "A: PROCEDURE;\nEND A;\n");
        write(dir, "B.pli", "B: PROCEDURE;\nEND B;\n");

        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        uut.process(dir.resolve("B.pli").toFile());
        assertThat(uut.build().nodes()).hasSize(2);

        // a fresh run with only A must not leak B
        uut.beginRun(dir);
        uut.process(dir.resolve("A.pli").toFile());
        CodeGraph g = uut.build();
        assertThat(g.nodes()).extracting(GraphNode::id).containsExactly("A");
    }

    @Test
    void matches_pliExtensions() {
        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        assertThat(uut.matches(new File("A.pli"))).isTrue();
        assertThat(uut.matches(new File("A.pl1"))).isTrue();
        assertThat(uut.matches(new File("A.PLI"))).isTrue();
        assertThat(uut.matches(new File("A.java"))).isFalse();
    }

    @Test
    void fixtures_mainPl1_graph() {
        PliCodeGraphBuilder uut = new PliCodeGraphBuilder();
        uut.beginRun(Path.of("src/test/resources/fixtures/pli"));
        uut.process(new File("src/test/resources/fixtures/pli/Main.pli"));
        CodeGraph g = uut.build();

        assertThat(g.nodes()).extracting(GraphNode::id).containsExactlyInAnyOrder("MAIN", "MAIN.NESTED");
        // CONTAINS MAIN → MAIN.NESTED
        assertThat(edgesOfType(g, EdgeType.CONTAINS))
                .anySatisfy(e -> {
                    assertThat(e.source()).isEqualTo("MAIN");
                    assertThat(e.target()).isEqualTo("MAIN.NESTED");
                });
        // CALL NESTED resolves internally to MAIN.NESTED
        assertThat(edgesOfType(g, EdgeType.CALL))
                .anySatisfy(e -> {
                    assertThat(e.source()).isEqualTo("MAIN");
                    assertThat(e.target()).isEqualTo("MAIN.NESTED");
                    assertThat(e.external()).isFalse();
                });
        // %INCLUDE MAINDCL is external (no MAINDCL file base)
        assertThat(edgesOfType(g, EdgeType.IMPORT))
                .anySatisfy(e -> {
                    assertThat(e.target()).isEqualTo("MAINDCL");
                    assertThat(e.external()).isTrue();
                });
    }
}
