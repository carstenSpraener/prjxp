package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

public class VisualBasicCodeGraphBuilderTest {

    private static final List<String> FIXTURE_FILES = List.of(
            "CustomerService.vb", "Form1.Designer.vb", "Form1.vb",
            "LegacyModule.bas", "LegacyClass.cls", "LegacyForm.frm",
            "BaseService.vb", "ILoader.vb", "Customer.vb", "External.vb");

    private final VisualBasicCodeGraphBuilder uut = new VisualBasicCodeGraphBuilder();

    private Path fixtureDir() throws Exception {
        URL url = getClass().getResource("/fixtures/vb-graph");
        assertThat(url).as("fixture dir /fixtures/vb-graph").isNotNull();
        return Path.of(url.toURI());
    }

    private File fixture(String name) throws Exception {
        return new File(fixtureDir().toFile(), name);
    }

    @Test
    public void matchesVisualBasicExtensions() {
        assertThat(uut.matches(new File("Example.vb"))).isTrue();
        assertThat(uut.matches(new File("Example.bas"))).isTrue();
        assertThat(uut.matches(new File("Example.cls"))).isTrue();
        assertThat(uut.matches(new File("Example.frm"))).isTrue();
        assertThat(uut.matches(new File("Example.java"))).isFalse();
        assertThat(uut.matches(new File("noextension"))).isFalse();
    }

    @Test
    public void buildsTypeAndMemberNodesWithChunkerIds() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        CodeGraph graph = uut.build();
        Map<String, GraphNode> byId = graph.nodeById();

        assertThat(byId).containsKeys(
                "CustomerService.CustomerService",
                "Form1.Form1",
                "LegacyClass.LegacyClass",
                "LegacyForm",
                "LegacyModule",
                "BaseService.BaseService",
                "ILoader.ILoader",
                "Customer.Customer",
                "External.External");
        assertThat(byId).containsKeys(
                "CustomerService.CustomerService.LoadCustomer",
                "CustomerService.CustomerService.ResetCounter",
                "CustomerService.CustomerService.Load",
                "Form1.Form1.InitializeComponent",
                "Form1.Form1.ShowIt",
                "LegacyClass.LegacyClass.Ping",
                "LegacyForm.Form_Load",
                "LegacyModule.DoWork",
                "LegacyModule.GetThing",
                "BaseService.BaseService.Log",
                "ILoader.ILoader.Load",
                "Customer.Customer.Greet",
                "External.External.Echo");

        // 9 types + 13 members
        assertThat(graph.nodes()).hasSize(22);
        assertThat(byId.get("CustomerService.CustomerService").isMethod()).isFalse();
        assertThat(byId.get("CustomerService.CustomerService.LoadCustomer").isMethod()).isTrue();
        assertThat(byId.get("CustomerService.CustomerService").language()).isEqualTo(VisualBasicCodeGraphBuilder.LANGUAGE);
        assertThat(byId.get("Form1.Form1.InitializeComponent").file()).isEqualTo("Form1.Designer.vb");
        assertThat(byId.get("Form1.Form1.ShowIt").file()).isEqualTo("Form1.vb");
    }

    @Test
    public void createsOneContainsEdgePerMember() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        List<GraphEdge> contains = uut.build().edges().stream()
                .filter(edge -> edge.type() == EdgeType.CONTAINS)
                .toList();

        assertThat(contains).hasSize(13);
        assertThat(contains).allSatisfy(edge -> {
            assertThat(edge.type()).isEqualTo(EdgeType.CONTAINS);
            assertThat(edge.external()).isFalse();
        });
        assertThat(contains)
                .extracting(GraphEdge::source, GraphEdge::target)
                .contains(
                        tuple("Form1.Form1", "Form1.Form1.ShowIt"),
                        tuple("LegacyModule", "LegacyModule.GetThing"));
    }

    @Test
    public void mergesPartialClassIntoExactlyOneTypeNode() throws Exception {
        uut.beginRun(fixtureDir());
        uut.process(fixture("Form1.Designer.vb"));
        uut.process(fixture("Form1.vb"));

        CodeGraph graph = uut.build();

        List<GraphNode> form1Nodes = graph.nodes().stream()
                .filter(node -> node.id().equals("Form1.Form1"))
                .toList();
        assertThat(form1Nodes).hasSize(1);
        assertThat(form1Nodes.get(0).isMethod()).isFalse();
        assertThat(graph.nodeById()).containsKeys("Form1.Form1.InitializeComponent", "Form1.Form1.ShowIt");
    }

    @Test
    public void buildIsIdempotent() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        assertThat(uut.build()).isEqualTo(uut.build());
    }

    @Test
    public void isIndependentOfProcessOrder() throws Exception {
        Path root = fixtureDir();

        VisualBasicCodeGraphBuilder first = new VisualBasicCodeGraphBuilder();
        first.beginRun(root);
        for (String name : FIXTURE_FILES) {
            first.process(fixture(name));
        }

        VisualBasicCodeGraphBuilder second = new VisualBasicCodeGraphBuilder();
        second.beginRun(root);
        for (String name : List.copyOf(FIXTURE_FILES).reversed()) {
            second.process(fixture(name));
        }

        assertThat(first.build()).isEqualTo(second.build());
    }

    @Test
    public void emptyProjectYieldsEmptyGraph(@TempDir Path tmp) {
        uut.beginRun(tmp);

        assertThat(uut.build()).isEqualTo(CodeGraph.empty());
    }

    @Test
    public void beginRunOnBareFolderWithoutProjectFileWorks(@TempDir Path tmp) {
        uut.beginRun(tmp);   // must not throw

        assertThat(uut.build()).isEqualTo(CodeGraph.empty());
    }

    @Test
    public void readsVbprojHintsInBeginRun(@TempDir Path tmp) throws Exception {
        Files.writeString(tmp.resolve("MyProject.vbproj"), """
                <Project xmlns="http://schemas.microsoft.com/developer/msbuild/2003">
                  <PropertyGroup><RootNamespace>Foo</RootNamespace></PropertyGroup>
                  <ItemGroup><Compile Include="A.vb" /></ItemGroup>
                </Project>
                """);

        uut.beginRun(tmp);   // must not throw; hints are advisory and do not affect node ids

        assertThat(uut.build()).isEqualTo(CodeGraph.empty());
    }

    @Test
    public void beginRunWithNullRootDoesNotThrow(@TempDir Path tmp) throws Exception {
        uut.beginRun(null);   // must not throw; hints fall back to empty

        uut.process(fixture("CustomerService.vb"));

        CodeGraph graph = uut.build();
        assertThat(graph.nodeById()).containsKey("CustomerService.CustomerService");
    }

    @Test
    public void processWithoutBeginRunFallsBackToAbsolutePath() throws Exception {
        File file = fixture("CustomerService.vb");

        uut.process(file);   // no beginRun -> projectRoot null -> absolute path as relFile

        CodeGraph graph = uut.build();
        GraphNode typeNode = graph.nodeById().get("CustomerService.CustomerService");
        assertThat(typeNode).isNotNull();
        assertThat(typeNode.file()).isEqualTo(file.getAbsolutePath());
    }

    @Test
    public void skipsFilesThatFailToScan() throws Exception {
        uut.beginRun(fixtureDir());
        uut.process(new File("/does/not/exist-12345.vb"));
        uut.process(fixture("CustomerService.vb"));

        CodeGraph graph = uut.build();

        assertThat(graph.nodeById()).containsKey("CustomerService.CustomerService");
        assertThat(graph.nodes()).hasSize(4);   // 1 type + 3 members of CustomerService
    }

    @Test
    public void fullFixtureGraphContainsAllResolvedEdgeTypes() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        List<GraphEdge> edges = uut.build().edges();

        assertThat(edges)
                .extracting(GraphEdge::type)
                .contains(EdgeType.EXTENDS, EdgeType.IMPLEMENTS, EdgeType.FIELD, EdgeType.PARAM, EdgeType.RETURN, EdgeType.CALL);
        // nothing but CONTAINS and the resolved types
        assertThat(edges).allSatisfy(edge -> assertThat(edge.type())
                .isIn(EdgeType.CONTAINS, EdgeType.EXTENDS, EdgeType.IMPLEMENTS, EdgeType.FIELD, EdgeType.PARAM, EdgeType.RETURN, EdgeType.CALL));
        // 13 CONTAINS + 5 resolved + 1 CALL
        assertThat(edges).hasSize(19);
    }

    @Test
    public void callEdgesResolveFieldReceiverToTheDeclaredType() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        // cache is a BaseService field -> stage 2 receiver resolution
        assertThat(uut.build().edges()).contains(
                new GraphEdge("CustomerService.CustomerService.LoadCustomer", "BaseService.BaseService.Log", EdgeType.CALL, false));
    }

    @Test
    public void selfCallProducesNoCallEdge() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        // Me.ResetCounter() inside ResetCounter is a self call -> dropped
        assertThat(uut.build().edges())
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("CustomerService.CustomerService.ResetCounter"));
    }

    @Test
    public void everyEdgeIsInternal() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        assertThat(uut.build().edges()).allSatisfy(edge -> assertThat(edge.external()).isFalse());
    }

    @Test
    public void externalClassProducesNoEdges() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        // its System.Object / List / String references are not in-project: no resolved edge
        assertThat(uut.build().edges())
                .filteredOn(edge -> !edge.type().isStructural())
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("External.External"));
    }

    @Test
    public void resolvedEdgesPointAtInProjectNodes() throws Exception {
        uut.beginRun(fixtureDir());
        for (String name : FIXTURE_FILES) {
            uut.process(fixture(name));
        }

        CodeGraph graph = uut.build();
        assertThat(graph.edges())
                .filteredOn(edge -> !edge.type().isStructural())
                .allSatisfy(edge -> assertThat(graph.nodeById()).containsKey(edge.target()));
    }
}
