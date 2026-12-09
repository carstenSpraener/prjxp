package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lptypescript.TypeScriptCodeChunker;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Tests for {@link TypeScriptCodeGraphBuilder}: the SPI lifecycle (beginRun/process/build),
 * the node/edge construction from the Phase-01 model, and the ID parity with the chunker.
 */
public class TypeScriptCodeGraphBuilderTest {

    @TempDir
    Path tempDir;

    TypeScriptCodeGraphBuilder builder;

    @BeforeEach
    public void setUp() {
        builder = new TypeScriptCodeGraphBuilder();
    }

    private File fixture(String name) {
        return new File(TypeScriptCodeGraphBuilderTest.class.getResource("/ts/graph/nodes/" + name).getFile());
    }

    // ------------------------------------------------------------------
    // matches
    // ------------------------------------------------------------------

    @Test
    public void matches_onlyTsFiles() {
        assertThat(builder.matches(new File("foo.ts"))).isTrue();
        assertThat(builder.matches(new File("FOO.TS"))).isTrue();
        assertThat(builder.matches(new File("foo.d.ts"))).isTrue();
        assertThat(builder.matches(new File("foo.tsx"))).isFalse();
        assertThat(builder.matches(new File("foo.js"))).isFalse();
        assertThat(builder.matches(new File("foo"))).isFalse();
    }

    // ------------------------------------------------------------------
    // Empty run
    // ------------------------------------------------------------------

    @Test
    public void emptyRun_buildsEmptyGraph() {
        builder.beginRun(tempDir);

        CodeGraph graph = builder.build();

        assertThat(graph).isEqualTo(CodeGraph.empty());
        assertThat(graph.nodes()).isEmpty();
        assertThat(graph.edges()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Fixtures
    // ------------------------------------------------------------------

    @Test
    public void calculator_typeAndMemberNodes_containsEdge() {
        File f = fixture("calculator.ts");
        builder.beginRun(f.getParentFile().toPath());
        builder.process(f);

        CodeGraph graph = builder.build();
        Map<String, GraphNode> byId = graph.nodeById();

        assertThat(byId).containsKeys("calculator.Calculator", "calculator.Calculator.add");
        assertThat(byId.get("calculator.Calculator").isMethod()).isFalse();
        assertThat(byId.get("calculator.Calculator.add").isMethod()).isTrue();
        assertThat(byId.get("calculator.Calculator").file()).isEqualTo("calculator.ts");
        assertThat(byId.get("calculator.Calculator").language()).isEqualTo(TypeScriptCodeGraphBuilder.LANGUAGE);
        assertThat(byId.get("calculator.Calculator").clusterId()).isNull();
        assertThat(byId.get("calculator.Calculator").weight()).isEqualTo(0.0);

        assertThat(graph.edges()).containsExactly(
                new GraphEdge("calculator.Calculator", "calculator.Calculator.add", EdgeType.CONTAINS, false));
    }

    @Test
    public void main_noTopLevelFunction_noNodes() {
        File f = fixture("main.ts");
        builder.beginRun(f.getParentFile().toPath());
        builder.process(f);

        CodeGraph graph = builder.build();

        assertThat(graph.nodes()).isEmpty();
        assertThat(graph.edges()).isEmpty();
    }

    @Test
    public void twoclasses_twoTypeNodes_memberContainsEdges_onlyContains() {
        File f = fixture("twoclasses.ts");
        builder.beginRun(f.getParentFile().toPath());
        builder.process(f);

        CodeGraph graph = builder.build();

        assertThat(graph.nodeById()).containsKeys(
                "twoclasses.Circle", "twoclasses.Square",
                "twoclasses.Circle.constructor", "twoclasses.Circle.area", "twoclasses.Square.area");
        assertThat(graph.edges()).hasSize(3);
        assertThat(graph.edges()).allSatisfy(e -> assertThat(e.type()).isEqualTo(EdgeType.CONTAINS));
        assertThat(graph.edges()).extracting(GraphEdge::source, GraphEdge::target).containsExactlyInAnyOrder(
                tuple("twoclasses.Circle", "twoclasses.Circle.constructor"),
                tuple("twoclasses.Circle", "twoclasses.Circle.area"),
                tuple("twoclasses.Square", "twoclasses.Square.area"));
    }

    // ------------------------------------------------------------------
    // Synthetic module node (only for sources with top-level functions)
    // ------------------------------------------------------------------

    @Test
    public void topLevelFunction_moduleNodeAndContainsEdge() throws Exception {
        File f = tempDir.resolve("helpers.ts").toFile();
        Files.writeString(f.toPath(), """
                export function greet(name: string)
                {
                  return "hi " + name;
                }
                """);
        builder.beginRun(tempDir);
        builder.process(f);

        CodeGraph graph = builder.build();
        Map<String, GraphNode> byId = graph.nodeById();

        assertThat(byId).containsKeys("helpers", "helpers.greet");
        assertThat(byId.get("helpers").isMethod()).isFalse();
        assertThat(byId.get("helpers.greet").isMethod()).isTrue();
        assertThat(byId.get("helpers").file()).isEqualTo("helpers.ts");
        assertThat(graph.edges()).containsExactly(
                new GraphEdge("helpers", "helpers.greet", EdgeType.CONTAINS, false));
    }

    // ------------------------------------------------------------------
    // ID parity with the chunker
    // ------------------------------------------------------------------

    @Test
    public void idParity_chunkIdsAreNodeIds() {
        TypeScriptCodeChunker chunker = new TypeScriptCodeChunker(1300, 100);
        for (String name : List.of("calculator.ts", "main.ts", "twoclasses.ts")) {
            File f = fixture(name);
            builder.beginRun(f.getParentFile().toPath());
            builder.process(f);
            Map<String, GraphNode> byId = builder.build().nodeById();

            for (PxChunk chunk : chunker.chunk(f).toList()) {
                String section = chunk.getMetadata().get(TypeScriptCodeChunker.MDKEY_CODESECTION);
                if ("classFrame".equals(section) || "method".equals(section)) {
                    assertThat(byId)
                            .as("chunk id '%s' of %s must be a graph node id", chunk.getId(), name)
                            .containsKey(chunk.getId());
                }
            }
        }
    }

    // ------------------------------------------------------------------
    // Idempotency + robustness
    // ------------------------------------------------------------------

    @Test
    public void buildTwice_idempotent() {
        File f = fixture("twoclasses.ts");
        builder.beginRun(f.getParentFile().toPath());
        builder.process(f);

        assertThat(builder.build()).isEqualTo(builder.build());
    }

    @Test
    public void process_missingFile_isSkipped() {
        builder.beginRun(tempDir);
        builder.process(tempDir.resolve("missing.ts").toFile());

        assertThat(builder.build()).isEqualTo(CodeGraph.empty());
    }

    @Test
    public void process_fileOutsideRoot_usesAbsolutePath() throws Exception {
        Path otherDir = Files.createTempDirectory("lptypescript-outside");
        File f = otherDir.resolve("lonely.ts").toFile();
        Files.writeString(f.toPath(), "export class Lonely {}\n");
        builder.beginRun(tempDir);
        builder.process(f);

        CodeGraph graph = builder.build();
        String expected = f.toPath().toAbsolutePath().normalize().toString().replace(File.separatorChar, '/');
        assertThat(graph.nodeById().get("lonely.Lonely").file()).isEqualTo(expected);
    }

    // ------------------------------------------------------------------
    // Phase 03: structural edges (edges/ fixtures)
    // ------------------------------------------------------------------

    private File edgeFixture(String name) {
        return new File(TypeScriptCodeGraphBuilderTest.class.getResource("/ts/graph/edges/" + name).getFile());
    }

    @Test
    public void edgesFixture_allStructuralEdges_noImport() {
        File dir = edgeFixture("base.ts").getParentFile();
        builder.beginRun(dir.toPath());
        builder.process(edgeFixture("base.ts"));
        builder.process(edgeFixture("impl.ts"));
        builder.process(edgeFixture("uses.ts"));

        CodeGraph graph = builder.build();
        Map<String, GraphNode> byId = graph.nodeById();

        assertThat(byId).hasSize(9);
        assertThat(byId).containsKeys(
                "base.Base", "base.Shape", "base.Point",
                "impl.Circle", "uses.Uses", "uses.Node",
                "base.Shape.area", "impl.Circle.area", "uses.Uses.scale");

        assertThat(graph.edges()).hasSize(11);
        assertThat(graph.edges()).extracting(GraphEdge::type, GraphEdge::source, GraphEdge::target)
                .containsExactlyInAnyOrder(
                        tuple(EdgeType.CONTAINS, "base.Shape", "base.Shape.area"),
                        tuple(EdgeType.CONTAINS, "impl.Circle", "impl.Circle.area"),
                        tuple(EdgeType.CONTAINS, "uses.Uses", "uses.Uses.scale"),
                        tuple(EdgeType.EXTENDS, "impl.Circle", "base.Base"),
                        tuple(EdgeType.IMPLEMENTS, "impl.Circle", "base.Shape"),
                        tuple(EdgeType.FIELD, "impl.Circle", "base.Point"),
                        tuple(EdgeType.FIELD, "uses.Uses", "impl.Circle"),
                        tuple(EdgeType.FIELD, "uses.Uses", "uses.Node"),
                        tuple(EdgeType.PARAM, "uses.Uses.scale", "impl.Circle"),
                        tuple(EdgeType.RETURN, "uses.Uses.scale", "impl.Circle"),
                        tuple(EdgeType.GENERIC_ARG, "uses.Uses", "impl.Circle"));
        assertThat(graph.edges()).as("no IMPORT edge is ever emitted")
                .noneMatch(e -> e.type() == EdgeType.IMPORT);
    }

    @Test
    public void edgesFixture_ambiguousHelper_noFieldEdge() {
        File dir = edgeFixture("ambiguous/a.ts").getParentFile();
        builder.beginRun(dir.toPath());
        builder.process(edgeFixture("ambiguous/a.ts"));
        builder.process(edgeFixture("ambiguous/b.ts"));
        builder.process(edgeFixture("ambiguous/use.ts"));

        CodeGraph graph = builder.build();

        assertThat(graph.nodeById()).containsKeys("a.Helper", "b.Helper", "use.Use");
        assertThat(graph.edges()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Phase 03: graph-only kinds (enum / type alias / interface signature)
    // ------------------------------------------------------------------

    @Test
    public void enumAndAlias_typeNodesWithoutChunks() throws Exception {
        File f = tempDir.resolve("colors.ts").toFile();
        Files.writeString(f.toPath(), """
                export enum Color {
                  Red,
                  Green,
                  Blue
                }

                export type ColorName = string;
                """);
        builder.beginRun(tempDir);
        builder.process(f);

        CodeGraph graph = builder.build();
        assertThat(graph.nodeById()).containsKeys("colors.Color", "colors.ColorName");
        assertThat(graph.edges()).isEmpty();

        List<PxChunk> chunks = new TypeScriptCodeChunker(1300, 100).chunk(f).toList();
        assertThat(chunks).isEmpty();
    }

    // ------------------------------------------------------------------
    // Phase 04: CALL edges (calls/ fixtures)
    // ------------------------------------------------------------------

    private File callFixture(String name) {
        return new File(TypeScriptCodeGraphBuilderTest.class.getResource("/ts/graph/calls/" + name).getFile());
    }

    @Test
    public void callsFixture_callEdges_nodeSetUnchanged() {
        File dir = callFixture("base.ts").getParentFile();
        builder.beginRun(dir.toPath());
        builder.process(callFixture("base.ts"));
        builder.process(callFixture("calculator.ts"));
        builder.process(callFixture("service.ts"));
        builder.process(callFixture("strings.ts"));

        CodeGraph graph = builder.build();
        Map<String, GraphNode> byId = graph.nodeById();

        // 16 nodes: 4 types + 12 members; CALL creates no new nodes (no module nodes:
        // no top-level functions in the fixture set)
        assertThat(byId).hasSize(16);
        assertThat(byId).containsKeys(
                "base.Base",
                "calculator.Calculator", "calculator.Calculator.constructor",
                "calculator.Calculator.add", "calculator.Calculator.check",
                "calculator.Calculator.compute", "calculator.Calculator.reset",
                "service.Service", "service.Service.run",
                "strings.Strings", "strings.Strings.c", "strings.Strings.run",
                "strings.Strings.quoted", "strings.Strings.chained", "strings.Strings.self");

        assertThat(graph.edges()).extracting(GraphEdge::type, GraphEdge::source, GraphEdge::target)
                .containsExactlyInAnyOrder(
                        // 12 CONTAINS edges (type → member)
                        tuple(EdgeType.CONTAINS, "base.Base", "base.Base.log"),
                        tuple(EdgeType.CONTAINS, "calculator.Calculator", "calculator.Calculator.constructor"),
                        tuple(EdgeType.CONTAINS, "calculator.Calculator", "calculator.Calculator.add"),
                        tuple(EdgeType.CONTAINS, "calculator.Calculator", "calculator.Calculator.check"),
                        tuple(EdgeType.CONTAINS, "calculator.Calculator", "calculator.Calculator.compute"),
                        tuple(EdgeType.CONTAINS, "calculator.Calculator", "calculator.Calculator.reset"),
                        tuple(EdgeType.CONTAINS, "service.Service", "service.Service.run"),
                        tuple(EdgeType.CONTAINS, "strings.Strings", "strings.Strings.c"),
                        tuple(EdgeType.CONTAINS, "strings.Strings", "strings.Strings.run"),
                        tuple(EdgeType.CONTAINS, "strings.Strings", "strings.Strings.quoted"),
                        tuple(EdgeType.CONTAINS, "strings.Strings", "strings.Strings.chained"),
                        tuple(EdgeType.CONTAINS, "strings.Strings", "strings.Strings.self"),
                        // Phase 03 structural edges
                        tuple(EdgeType.EXTENDS, "calculator.Calculator", "base.Base"),
                        tuple(EdgeType.FIELD, "service.Service", "calculator.Calculator"),
                        tuple(EdgeType.PARAM, "strings.Strings.chained", "strings.Strings"),
                        // 6 CALL edges
                        tuple(EdgeType.CALL, "calculator.Calculator.add", "calculator.Calculator.check"),
                        tuple(EdgeType.CALL, "calculator.Calculator.constructor", "base.Base.log"),
                        tuple(EdgeType.CALL, "calculator.Calculator.compute", "calculator.Calculator.add"),
                        tuple(EdgeType.CALL, "calculator.Calculator.compute", "calculator.Calculator.constructor"),
                        tuple(EdgeType.CALL, "service.Service.run", "calculator.Calculator.add"),
                        tuple(EdgeType.CALL, "service.Service.run", "calculator.Calculator.reset"));
    }

    @Test
    public void callsFixture_noSelfCallEdges() {
        File dir = callFixture("base.ts").getParentFile();
        builder.beginRun(dir.toPath());
        builder.process(callFixture("base.ts"));
        builder.process(callFixture("calculator.ts"));
        builder.process(callFixture("service.ts"));
        builder.process(callFixture("strings.ts"));

        CodeGraph graph = builder.build();

        assertThat(graph.edges()).filteredOn(e -> e.type() == EdgeType.CALL)
                .noneMatch(e -> e.source().equals(e.target()));
    }

    @Test
    public void interfaceSignature_memberNodeAndContainsWithoutChunk() throws Exception {
        File f = tempDir.resolve("shape.ts").toFile();
        Files.writeString(f.toPath(), """
                export interface Shape {
                  area(): number;
                  move(x: number, y: number): void;
                }
                """);
        builder.beginRun(tempDir);
        builder.process(f);

        CodeGraph graph = builder.build();
        assertThat(graph.nodeById()).containsKeys("shape.Shape", "shape.Shape.area", "shape.Shape.move");
        assertThat(graph.edges()).containsExactlyInAnyOrder(
                new GraphEdge("shape.Shape", "shape.Shape.area", EdgeType.CONTAINS, false),
                new GraphEdge("shape.Shape", "shape.Shape.move", EdgeType.CONTAINS, false));

        List<PxChunk> chunks = new TypeScriptCodeChunker(1300, 100).chunk(f).toList();
        assertThat(chunks).extracting(c -> c.getMetadata().get(TypeScriptCodeChunker.MDKEY_CODESECTION))
                .containsExactly("classFrame");
    }
}
