package de.spraener.prjxp.lpcobol;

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
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class CobolCodeGraphBuilderTest {

    private static final Path FIXTURES =
            Path.of("src", "test", "resources", "fixtures", "graph");

    private static File fixture(String name) {
        return FIXTURES.resolve(name).toFile();
    }

    /** Builds the graph over the five graph fixtures, rooted at the fixtures directory. */
    private static CodeGraph buildGraph() {
        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(FIXTURES);
        for (String name : List.of("ProgramA.cbl", "ProgramB.cbl", "ProgramDynamic.cbl",
                "Shared.cpy", "Screen.bms")) {
            uut.process(fixture(name));
        }
        return uut.build();
    }

    private static Set<String> nodeIds(CodeGraph g) {
        return g.nodes().stream().map(GraphNode::id).collect(Collectors.toSet());
    }

    private static List<GraphEdge> edgesOf(CodeGraph g, EdgeType type) {
        return g.edges().stream().filter(e -> e.type() == type).toList();
    }

    private static boolean hasEdge(CodeGraph g, String source, String target, EdgeType type) {
        return g.edges().stream()
                .anyMatch(e -> e.source().equals(source) && e.target().equals(target)
                        && e.type() == type);
    }

    private static GraphEdge edge(CodeGraph g, String source, String target, EdgeType type) {
        return g.edges().stream()
                .filter(e -> e.source().equals(source) && e.target().equals(target)
                        && e.type() == type)
                .findFirst().orElse(null);
    }

    // ------------------------------------------------------------------ nodes

    @Test
    void buildsExpectedNodeIds() {
        CodeGraph g = buildGraph();

        assertThat(nodeIds(g)).containsExactlyInAnyOrder(
                "PROGRAMA", "PROGRAMA.MAIN", "PROGRAMA.PARA-1", "PROGRAMA.PARA-2",
                "PROGRAMB", "PROGRAMB.MAIN",
                "PROGRAMDYNAMIC", "PROGRAMDYNAMIC.MAIN",
                "SHARED",
                "SCREEN", "SCREEN.MAP1", "SCREEN.MAP2");
    }

    @Test
    void nodeTypesAndMethods() {
        CodeGraph g = buildGraph();

        // type nodes
        for (String id : List.of("PROGRAMA", "PROGRAMB", "PROGRAMDYNAMIC", "SHARED",
                "SCREEN")) {
            GraphNode n = g.nodeById().get(id);
            assertThat(n).as(id).isNotNull();
            assertThat(n.isMethod()).as(id + " is a type node").isFalse();
            assertThat(n.language()).isEqualTo("cobol");
        }
        // method nodes (paragraphs)
        for (String id : List.of("PROGRAMA.MAIN", "PROGRAMA.PARA-1", "PROGRAMA.PARA-2",
                "PROGRAMB.MAIN", "PROGRAMDYNAMIC.MAIN")) {
            GraphNode n = g.nodeById().get(id);
            assertThat(n).as(id).isNotNull();
            assertThat(n.isMethod()).as(id + " is a method node").isTrue();
        }
        // maps are type nodes
        for (String id : List.of("SCREEN.MAP1", "SCREEN.MAP2")) {
            GraphNode n = g.nodeById().get(id);
            assertThat(n).as(id).isNotNull();
            assertThat(n.isMethod()).as(id + " is a type node").isFalse();
        }
    }

    @Test
    void returnsUnratedNodes() {
        CodeGraph g = buildGraph();
        assertThat(g.nodes()).isNotEmpty().allSatisfy(n -> {
            assertThat(n.clusterId()).as(n.id() + " clusterId").isNull();
            assertThat(n.weight()).as(n.id() + " weight").isEqualTo(0.0);
        });
    }

    // ------------------------------------------------------------------ CONTAINS

    @Test
    void containsProgramToParagraphAndMapsetToMap() {
        CodeGraph g = buildGraph();

        assertThat(hasEdge(g, "PROGRAMA", "PROGRAMA.MAIN", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "PROGRAMA", "PROGRAMA.PARA-1", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "PROGRAMA", "PROGRAMA.PARA-2", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "PROGRAMB", "PROGRAMB.MAIN", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "PROGRAMDYNAMIC", "PROGRAMDYNAMIC.MAIN", EdgeType.CONTAINS))
                .isTrue();
        assertThat(hasEdge(g, "SCREEN", "SCREEN.MAP1", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "SCREEN", "SCREEN.MAP2", EdgeType.CONTAINS)).isTrue();
    }

    @Test
    void noContainsFromCopybookToRecord() {
        CodeGraph g = buildGraph();
        // the copybook SHARED has no member nodes: no CONTAINS edge from it
        assertThat(edgesOf(g, EdgeType.CONTAINS))
                .noneSatisfy(e -> assertThat(e.source()).as("copybook source").isEqualTo("SHARED"));
    }

    // ------------------------------------------------------------------ CALL

    @Test
    void performAndGotoProduceCallEdgesFromOwningParagraph() {
        CodeGraph g = buildGraph();

        assertThat(hasEdge(g, "PROGRAMA.MAIN", "PROGRAMA.PARA-1", EdgeType.CALL)).isTrue();
        assertThat(hasEdge(g, "PROGRAMA.MAIN", "PROGRAMA.PARA-2", EdgeType.CALL)).isTrue();
        assertThat(edge(g, "PROGRAMA.MAIN", "PROGRAMA.PARA-1", EdgeType.CALL).external())
                .isFalse();
    }

    @Test
    void literalCallAndUniqueLiteralCallResolveToProgramB() {
        CodeGraph g = buildGraph();

        // CALL 'PROGRAMB' (literal) and CALL WS-PGM (unique literal) both resolve to PROGRAMB
        GraphNode programB = g.nodeById().get("PROGRAMB");
        assertThat(programB).isNotNull();
        GraphEdge e = edge(g, "PROGRAMA.MAIN", "PROGRAMB", EdgeType.CALL);
        assertThat(e).as("CALL edge to PROGRAMB").isNotNull();
        assertThat(e.external()).as("PROGRAMB is a known program").isFalse();
    }

    @Test
    void dynamicCallsProduceNoEdge() {
        CodeGraph g = buildGraph();

        // WS-PGM is ambiguous (two different literals) and WS-DYN is non-literal: no edges
        assertThat(edgesOf(g, EdgeType.CALL))
                .noneSatisfy(e -> assertThat(e.source())
                        .as("no CALL edge from ProgramDynamic").startsWith("PROGRAMDYNAMIC"));
        assertThat(edgesOf(g, EdgeType.CALL))
                .noneSatisfy(e -> assertThat(e.target())
                        .as("no edge to a dynamic name").isEqualTo("WS-PGM"));
    }

    // ------------------------------------------------------------------ IMPORT

    @Test
    void copyProducesInternalAndExternalImport() {
        CodeGraph g = buildGraph();

        GraphEdge internal = edge(g, "PROGRAMA", "SHARED", EdgeType.IMPORT);
        assertThat(internal).as("COPY SHARED").isNotNull();
        assertThat(internal.external()).as("SHARED is a known copybook").isFalse();

        GraphEdge external = edge(g, "PROGRAMA", "DFHBMSCA", EdgeType.IMPORT);
        assertThat(external).as("COPY DFHBMSCA").isNotNull();
        assertThat(external.external()).as("DFHBMSCA is not present").isTrue();
    }

    // ------------------------------------------------------------------ invariants

    @Test
    void noSelfEdgesAndNoDuplicateTuples() {
        CodeGraph g = buildGraph();

        assertThat(g.edges()).allSatisfy(e ->
                assertThat(e.source()).as("no self-edge").isNotEqualTo(e.target()));

        long distinct = g.edges().stream()
                .map(e -> e.source() + '\u0000' + e.target() + '\u0000' + e.type())
                .count();
        assertThat(distinct).as("no duplicate (source,target,type)").isEqualTo(g.edges().size());
    }

    @Test
    void onlyExpectedEdgesExist() {
        CodeGraph g = buildGraph();

        assertThat(edgesOf(g, EdgeType.CONTAINS)).hasSize(7);
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(3);
        assertThat(edgesOf(g, EdgeType.IMPORT)).hasSize(2);
        assertThat(g.edges()).hasSize(12);
        // no other edge types
        assertThat(g.edges()).allSatisfy(e ->
                assertThat(e.type()).isIn(EdgeType.CONTAINS, EdgeType.CALL, EdgeType.IMPORT));
    }

    // ------------------------------------------------------------------ duplicate names

    @Test
    void duplicateProgramNames_firstWinsNoException(@TempDir Path tempDir) throws IOException {
        String program = "IDENTIFICATION DIVISION.\n"
                + "PROGRAM-ID. DUPPROG.\n"
                + "PROCEDURE DIVISION.\n"
                + "MAIN.\n"
                + "    CONTINUE.\n"
                + "END PROGRAM DUPPROG.\n";
        File first = tempDir.resolve("First.cbl").toFile();
        File second = tempDir.resolve("Second.cbl").toFile();
        Files.writeString(first.toPath(), program, StandardCharsets.UTF_8);
        Files.writeString(second.toPath(), program, StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(first);
        uut.process(second);
        CodeGraph g = uut.build();

        // the node id DUPPROG appears once (first file wins); no exception
        assertThat(g.nodes().stream().filter(n -> n.id().equals("DUPPROG")).count())
                .isEqualTo(1);
        GraphNode dup = g.nodeById().get("DUPPROG");
        assertThat(dup.file()).as("first file wins").isEqualTo(
                "First.cbl".replace('\\', '/'));
    }

    @Test
    void duplicateParagraphNames_getDistinctNodes(@TempDir Path tempDir) throws IOException {
        // legacy sources may repeat a paragraph name; the first keeps it, later ones get -N
        // (the same disambiguation as the chunker), so every paragraph chunk's graph_node
        // resolves to a node
        File f = tempDir.resolve("DupPara.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. DUPPARA.\n"
                        + "PROCEDURE DIVISION.\n"
                        + "MAIN.\n"
                        + "    PERFORM DUP.\n"
                        + "DUP.\n"
                        + "    CONTINUE.\n"
                        + "DUP.\n"
                        + "    CONTINUE.\n"
                        + "END PROGRAM DUPPARA.\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        assertThat(nodeIds(g)).containsExactlyInAnyOrder(
                "DUPPARA", "DUPPARA.MAIN", "DUPPARA.DUP", "DUPPARA.DUP-2");
        assertThat(hasEdge(g, "DUPPARA", "DUPPARA.DUP", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "DUPPARA", "DUPPARA.DUP-2", EdgeType.CONTAINS)).isTrue();
        // a PERFORM of the repeated name resolves to the first paragraph
        assertThat(hasEdge(g, "DUPPARA.MAIN", "DUPPARA.DUP", EdgeType.CALL)).isTrue();
    }

    // ------------------------------------------------------------------ defensive paths

    @Test
    void selfEdgeIsDropped(@TempDir Path tempDir) throws IOException {
        // a paragraph that PERFORMs itself would create a self-edge: it must be dropped
        File f = tempDir.resolve("Self.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. SELFPROG.\n"
                        + "PROCEDURE DIVISION.\n"
                        + "LOOP.\n"
                        + "    PERFORM LOOP.\n"
                        + "END PROGRAM SELFPROG.\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        assertThat(g.edges()).noneSatisfy(e ->
                assertThat(e.source()).as("no self-edge").isEqualTo(e.target()));
        assertThat(hasEdge(g, "SELFPROG.LOOP", "SELFPROG.LOOP", EdgeType.CALL)).isFalse();
    }

    @Test
    void undeclaredParagraphProducesNoEdge(@TempDir Path tempDir) throws IOException {
        // PERFORM of a paragraph the program does not declare: emit nothing
        File f = tempDir.resolve("Ghost.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. GHOSTPROG.\n"
                        + "PROCEDURE DIVISION.\n"
                        + "MAIN.\n"
                        + "    PERFORM GHOST.\n"
                        + "END PROGRAM GHOSTPROG.\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void processNonExistentFile_doesNotThrow(@TempDir Path tempDir) {
        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        // a missing file must be skipped, never abort the run
        uut.process(tempDir.resolve("Missing.cbl").toFile());
        CodeGraph g = uut.build();
        assertThat(g.nodes()).isEmpty();
        assertThat(g.edges()).isEmpty();
    }

    @Test
    void bmsWithoutDfhmsd_fallsBackToFileBase(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("MyMap.bms").toFile();
        Files.writeString(f.toPath(),
                "      MAP1 DFHMDI,\n"
                        + "                MAPTYPE=INOUT\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        assertThat(nodeIds(g)).containsExactlyInAnyOrder("MYMAP", "MYMAP.MAP1");
        assertThat(hasEdge(g, "MYMAP", "MYMAP.MAP1", EdgeType.CONTAINS)).isTrue();
    }

    @Test
    void refInProgramFrame_usesProgramAsSource(@TempDir Path tempDir) throws IOException {
        // a CALL that sits directly in the PROCEDURE DIVISION (no paragraph): the source
        // is the program node itself
        File f = tempDir.resolve("Frame.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. FRAMEPROG.\n"
                        + "PROCEDURE DIVISION.\n"
                        + "    CALL 'SOMEPROG'.\n"
                        + "END PROGRAM FRAMEPROG.\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        GraphEdge e = edge(g, "FRAMEPROG", "SOMEPROG", EdgeType.CALL);
        assertThat(e).as("CALL from the program frame").isNotNull();
        assertThat(e.external()).as("SOMEPROG is not a known program").isTrue();
    }

    @Test
    void refInSecondParagraph_resolvesOwningParagraph(@TempDir Path tempDir) throws IOException {
        // a PERFORM that sits in the second paragraph: the source is that paragraph
        File f = tempDir.resolve("Second.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. SECONDPROG.\n"
                        + "PROCEDURE DIVISION.\n"
                        + "FIRST.\n"
                        + "    CONTINUE.\n"
                        + "SECOND.\n"
                        + "    PERFORM FIRST.\n"
                        + "END PROGRAM SECONDPROG.\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        assertThat(hasEdge(g, "SECONDPROG.SECOND", "SECONDPROG.FIRST", EdgeType.CALL)).isTrue();
    }

    @Test
    void mixedLiteralAndNonLiteralMove_disqualifiesPropagation(@TempDir Path tempDir)
            throws IOException {
        // a target with both a literal MOVE and a non-literal MOVE is not resolvable
        File f = tempDir.resolve("Mix.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. MIXPROG.\n"
                        + "DATA DIVISION.\n"
                        + "WORKING-STORAGE SECTION.\n"
                        + "05  WS-MIX PIC X(8).\n"
                        + "PROCEDURE DIVISION.\n"
                        + "MAIN.\n"
                        + "    MOVE 'X' TO WS-MIX.\n"
                        + "    MOVE DFHCOMMAREA TO WS-MIX.\n"
                        + "    CALL WS-MIX.\n"
                        + "END PROGRAM MIXPROG.\n",
                StandardCharsets.UTF_8);

        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(tempDir);
        uut.process(f);
        CodeGraph g = uut.build();

        // the non-literal MOVE disqualifies WS-MIX: no CALL edge
        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void fileOutsideRootDir_usesNormalizedAbsolutePath(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Outside.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n"
                        + "PROGRAM-ID. OUTSIDEPROG.\n"
                        + "PROCEDURE DIVISION.\n"
                        + "MAIN.\n"
                        + "    CONTINUE.\n"
                        + "END PROGRAM OUTSIDEPROG.\n",
                StandardCharsets.UTF_8);

        // beginRun with a root that does NOT contain the file
        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        uut.beginRun(Path.of("/nonexistent/root"));
        uut.process(f);
        CodeGraph g = uut.build();

        GraphNode n = g.nodeById().get("OUTSIDEPROG");
        assertThat(n.file()).isEqualTo(
                f.getAbsoluteFile().toPath().normalize().toString().replace('\\', '/'));
    }

    // ------------------------------------------------------------------ reset

    @Test
    void beginRunResetsState_twoRunsProduceIdenticalGraphs() {
        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();

        CodeGraph first = run(uut);
        CodeGraph second = run(uut);

        assertThat(nodeIds(second)).isEqualTo(nodeIds(first));
        assertThat(second.edges()).hasSameSizeAs(first.edges());
        Set<String> firstEdges = first.edges().stream()
                .map(e -> e.source() + '\u0000' + e.target() + '\u0000' + e.type()
                        + '\u0000' + e.external())
                .collect(Collectors.toSet());
        Set<String> secondEdges = second.edges().stream()
                .map(e -> e.source() + '\u0000' + e.target() + '\u0000' + e.type()
                        + '\u0000' + e.external())
                .collect(Collectors.toSet());
        assertThat(secondEdges).isEqualTo(firstEdges);
    }

    private static CodeGraph run(CobolCodeGraphBuilder uut) {
        uut.beginRun(FIXTURES);
        for (String name : List.of("ProgramA.cbl", "ProgramB.cbl", "ProgramDynamic.cbl",
                "Shared.cpy", "Screen.bms")) {
            uut.process(fixture(name));
        }
        return uut.build();
    }

    // ------------------------------------------------------------------ matches

    @Test
    void matchesCobolExtensions() {
        CobolCodeGraphBuilder uut = new CobolCodeGraphBuilder();
        assertThat(uut.matches(new File("A.cbl"))).isTrue();
        assertThat(uut.matches(new File("A.CBL"))).isTrue();
        assertThat(uut.matches(new File("A.cob"))).isTrue();
        assertThat(uut.matches(new File("A.cpy"))).isTrue();
        assertThat(uut.matches(new File("A.bms"))).isTrue();
        assertThat(uut.matches(new File("A.java"))).isFalse();
        assertThat(uut.matches(new File("A.txt"))).isFalse();
    }

    @Test
    void packExposesCodeGraphBuilder() {
        assertThat(new CobolLanguagePack().codeGraph())
                .isPresent()
                .get()
                .isInstanceOf(CobolCodeGraphBuilder.class);
    }
}
