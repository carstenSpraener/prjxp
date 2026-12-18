package de.spraener.prjxp.lpjcl;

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

class JclCodeGraphBuilderTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/jcl/" + name);
    }

    private CodeGraph build(File... files) {
        JclCodeGraphBuilder builder = new JclCodeGraphBuilder();
        builder.beginRun(files[0].getAbsoluteFile().toPath().getParent());
        for (File f : files) {
            builder.process(f);
        }
        return builder.build();
    }

    private static boolean hasEdge(CodeGraph graph, String source, String target, EdgeType type) {
        return graph.edges().stream()
                .anyMatch(e -> e.source().equals(source) && e.target().equals(target)
                        && e.type() == type);
    }

    private static GraphEdge edge(CodeGraph graph, String source, String target, EdgeType type) {
        return graph.edges().stream()
                .filter(e -> e.source().equals(source) && e.target().equals(target)
                        && e.type() == type)
                .findFirst().orElse(null);
    }

    private static boolean hasNode(CodeGraph graph, String id) {
        return graph.nodes().stream().anyMatch(n -> n.id().equals(id));
    }

    // ------------------------------------------------------------------ CardDemo.jcl

    @Test
    void cardDemo_containerAndStepNodes() {
        CodeGraph graph = build(fixture("CardDemo.jcl"));

        assertThat(hasNode(graph, "BNKSTMTC")).isTrue();
        assertThat(hasNode(graph, "BNKSTMTC.BNKCSTMT")).isTrue();
        assertThat(hasNode(graph, "BNKSTMTC.BNKUPDTE")).isTrue();
        assertThat(hasNode(graph, "BNKSTMTC.BNKREPORT")).isTrue();

        GraphNode container = graph.nodeById().get("BNKSTMTC");
        assertThat(container.isMethod()).isFalse();
        assertThat(container.language()).isEqualTo("jcl");
        GraphNode step = graph.nodeById().get("BNKSTMTC.BNKCSTMT");
        assertThat(step.isMethod()).isTrue();
    }

    @Test
    void cardDemo_containsEdges() {
        CodeGraph graph = build(fixture("CardDemo.jcl"));

        assertThat(hasEdge(graph, "BNKSTMTC", "BNKSTMTC.BNKCSTMT", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(graph, "BNKSTMTC", "BNKSTMTC.BNKUPDTE", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(graph, "BNKSTMTC", "BNKSTMTC.BNKREPORT", EdgeType.CONTAINS)).isTrue();
    }

    @Test
    void cardDemo_callEdgesForPgm() {
        CodeGraph graph = build(fixture("CardDemo.jcl"));

        assertThat(hasEdge(graph, "BNKSTMTC.BNKCSTMT", "IKJEFT01", EdgeType.CALL)).isTrue();
        assertThat(hasEdge(graph, "BNKSTMTC.BNKUPDTE", "BNKUPDTE", EdgeType.CALL)).isTrue();
        assertThat(hasEdge(graph, "BNKSTMTC.BNKREPORT", "BNKREPORT", EdgeType.CALL)).isTrue();
    }

    @Test
    void cardDemo_unknownProgramsAreExternal() {
        CodeGraph graph = build(fixture("CardDemo.jcl"));

        // none of the PGM targets is a JCL container in this builder -> external
        assertThat(edge(graph, "BNKSTMTC.BNKCSTMT", "IKJEFT01", EdgeType.CALL).external()).isTrue();
        assertThat(edge(graph, "BNKSTMTC.BNKUPDTE", "BNKUPDTE", EdgeType.CALL).external()).isTrue();
        assertThat(edge(graph, "BNKSTMTC.BNKREPORT", "BNKREPORT", EdgeType.CALL).external()).isTrue();
    }

    // ------------------------------------------------------------------ Symbolic.jcl

    @Test
    void symbolic_setResolvesToCallEdge() {
        CodeGraph graph = build(fixture("Symbolic.jcl"));

        // SET PGM=BNKUPDTE -> EXEC PGM=&PGM resolves
        assertThat(hasEdge(graph, "SYMJOB.SYMSTEP1", "BNKUPDTE", EdgeType.CALL)).isTrue();
        // chained: SET CHAIN=&TARGET, SET TARGET=BNKREPORT -> EXEC PGM=&CHAIN resolves
        assertThat(hasEdge(graph, "SYMJOB.SYMSTEP3", "BNKREPORT", EdgeType.CALL)).isTrue();
    }

    @Test
    void symbolic_unresolvedSymbolicProducesNoEdge() {
        CodeGraph graph = build(fixture("Symbolic.jcl"));

        // PGM=&UNKNOWN has no SET -> no edge at all
        assertThat(graph.edges().stream()
                .filter(e -> e.source().equals("SYMJOB.SYMSTEP2"))
                .count()).isZero();
    }

    @Test
    void symbolic_resolvedTargetsAreExternal() {
        CodeGraph graph = build(fixture("Symbolic.jcl"));

        assertThat(edge(graph, "SYMJOB.SYMSTEP1", "BNKUPDTE", EdgeType.CALL).external()).isTrue();
        assertThat(edge(graph, "SYMJOB.SYMSTEP3", "BNKREPORT", EdgeType.CALL).external()).isTrue();
    }

    // ------------------------------------------------------------------ PROC= target

    @Test
    void procTargetThatIsKnownContainerIsInternal(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("UsesProc.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n"
                        + "//S1 EXEC PROC=REPROC\n"
                        + "//REPROC PROC LIST=ALL\n"
                        + "//PEND\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(f);

        GraphEdge call = edge(graph, "MYJOB.S1", "REPROC", EdgeType.CALL);
        assertThat(call).isNotNull();
        assertThat(call.external()).as("REPROC is a known container").isFalse();
    }

    @Test
    void procTargetThatIsUnknownIsExternal(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("UsesUnknownProc.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n"
                        + "//S1 EXEC PROC=OTHERPROC\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(f);

        assertThat(edge(graph, "MYJOB.S1", "OTHERPROC", EdgeType.CALL).external()).isTrue();
    }

    // ------------------------------------------------------------------ robustness

    @Test
    void duplicateContainerNameFirstWins(@TempDir Path tempDir) throws IOException {
        File f1 = tempDir.resolve("A.jcl").toFile();
        Files.writeString(f1.toPath(),
                "//SAME JOB (001),RUN\n//S1 EXEC PGM=X\n", StandardCharsets.UTF_8);
        File f2 = tempDir.resolve("B.jcl").toFile();
        Files.writeString(f2.toPath(),
                "//SAME JOB (002),RUN\n//S2 EXEC PGM=Y\n", StandardCharsets.UTF_8);

        CodeGraph graph = build(f1, f2);

        // the container node is created once (first file wins); both files' steps exist
        long containerNodes = graph.nodes().stream().filter(n -> n.id().equals("SAME")).count();
        assertThat(containerNodes).isEqualTo(1);
        assertThat(hasNode(graph, "SAME.S1")).isTrue();
        assertThat(hasNode(graph, "SAME.S2")).isTrue();
    }

    @Test
    void selfEdgeIsDropped(@TempDir Path tempDir) throws IOException {
        // a step whose PGM equals its own step id would be a self-edge; it must be dropped
        File f = tempDir.resolve("Self.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n"
                        + "//MYJOB EXEC PGM=MYJOB\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(f);

        // the step id is MYJOB.MYJOB; PGM=MYJOB targets the container, not the step -> not a self-edge
        assertThat(hasEdge(graph, "MYJOB.MYJOB", "MYJOB", EdgeType.CALL)).isTrue();
        assertThat(graph.edges().stream()
                .noneMatch(e -> e.source().equals(e.target()))).isTrue();
    }

    @Test
    void duplicateStepNames_getDistinctNodesAndEdges(@TempDir Path tempDir) throws IOException {
        // two steps with the same name in one container: the first keeps its name, the second
        // gets a -N suffix (the same disambiguation as the chunker), so no duplicate node ids
        File f = tempDir.resolve("Dup.jcl").toFile();
        Files.writeString(f.toPath(),
                "//MYJOB JOB (001),RUN\n"
                        + "//S1 EXEC PGM=X\n"
                        + "//S1 EXEC PGM=X\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(f);

        assertThat(hasNode(graph, "MYJOB.S1")).isTrue();
        assertThat(hasNode(graph, "MYJOB.S1-2")).isTrue();
        assertThat(hasEdge(graph, "MYJOB", "MYJOB.S1", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(graph, "MYJOB", "MYJOB.S1-2", EdgeType.CONTAINS)).isTrue();
        long calls = graph.edges().stream()
                .filter(e -> e.source().equals("MYJOB.S1") && e.target().equals("X")
                        && e.type() == EdgeType.CALL)
                .count();
        assertThat(calls).isEqualTo(1);
        long callsSecond = graph.edges().stream()
                .filter(e -> e.source().equals("MYJOB.S1-2") && e.target().equals("X")
                        && e.type() == EdgeType.CALL)
                .count();
        assertThat(callsSecond).isEqualTo(1);
    }

    @Test
    void matches_jclExtensions() {
        JclCodeGraphBuilder uut = new JclCodeGraphBuilder();
        assertThat(uut.matches(new File("A.jcl"))).isTrue();
        assertThat(uut.matches(new File("A.prc"))).isTrue();
        assertThat(uut.matches(new File("A.proc"))).isTrue();
        assertThat(uut.matches(new File("A.cbl"))).isFalse();
    }

    @Test
    void beginRunResetsState(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("A.jcl").toFile();
        Files.writeString(f.toPath(), "//MYJOB JOB (001),RUN\n//S1 EXEC PGM=X\n",
                StandardCharsets.UTF_8);

        JclCodeGraphBuilder builder = new JclCodeGraphBuilder();
        builder.beginRun(tempDir);
        builder.process(f);
        CodeGraph first = builder.build();
        int firstSize = first.nodes().size();

        builder.beginRun(tempDir); // reset
        CodeGraph empty = builder.build();
        assertThat(empty.nodes()).isEmpty();
        assertThat(empty.edges()).isEmpty();

        builder.process(f);
        CodeGraph second = builder.build();
        assertThat(second.nodes()).hasSize(firstSize);
    }
}
