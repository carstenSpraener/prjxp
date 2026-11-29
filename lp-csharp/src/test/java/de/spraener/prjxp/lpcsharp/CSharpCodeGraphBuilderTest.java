package de.spraener.prjxp.lpcsharp;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class CSharpCodeGraphBuilderTest {

    private static final String CALCULATOR = """
            namespace Acme
            {
                public class Calculator
                {
                    private int count;

                    public Calculator()
                    {
                        count = 0;
                    }

                    public int Add(int a, int b)
                    {
                        return a + b;
                    }

                    public class Nested
                    {
                        public void Run() { }
                    }
                }
            }
            """;

    @TempDir
    Path tempDir;

    private File write(String name, String content) throws IOException {
        Path file = tempDir.resolve(name);
        Files.writeString(file, content);
        return file.toFile();
    }

    private CodeGraph build(File... files) {
        CSharpCodeGraphBuilder builder = new CSharpCodeGraphBuilder();
        builder.beginRun(tempDir);
        for (File f : files) {
            builder.process(f);
        }
        return builder.build();
    }

    private static Set<String> nodeIds(CodeGraph graph) {
        return graph.nodes().stream().map(GraphNode::id).collect(Collectors.toSet());
    }

    @Test
    void buildsTypeAndMemberNodes() throws IOException {
        CodeGraph graph = build(write("Calculator.cs", CALCULATOR));

        assertThat(nodeIds(graph)).contains(
                "Acme.Calculator",
                "Acme.Calculator.Calculator()",
                "Acme.Calculator.Add(int a, int b)",
                "Acme.Calculator.Nested",
                "Acme.Calculator.Nested.Run()");
    }

    @Test
    void containsEdgesLinkTypesToTheirMembers() throws IOException {
        CodeGraph graph = build(write("Calculator.cs", CALCULATOR));

        assertThat(graph.edges()).contains(
                new GraphEdge("Acme.Calculator", "Acme.Calculator.Add(int a, int b)", EdgeType.CONTAINS, false),
                new GraphEdge("Acme.Calculator.Nested", "Acme.Calculator.Nested.Run()", EdgeType.CONTAINS, false));
    }

    @Test
    void methodsAreMarkedAsMethodsTypesAreNot() throws IOException {
        CodeGraph graph = build(write("Calculator.cs", CALCULATOR));

        assertThat(graph.nodeById().get("Acme.Calculator").isMethod()).isFalse();
        assertThat(graph.nodeById().get("Acme.Calculator.Nested").isMethod()).isFalse();
        assertThat(graph.nodeById().get("Acme.Calculator.Add(int a, int b)").isMethod()).isTrue();
        assertThat(graph.nodeById().get("Acme.Calculator.Calculator()").isMethod()).isTrue();
        assertThat(graph.nodes()).allSatisfy(n -> assertThat(n.language()).isEqualTo("csharp"));
    }

    @Test
    void filePathsAreProjectRelative() throws IOException {
        CodeGraph graph = build(write("Calculator.cs", CALCULATOR));
        assertThat(graph.nodeById().get("Acme.Calculator").file()).isEqualTo("Calculator.cs");
    }

    @Test
    void nodeIdsMatchChunkIds() throws IOException {
        File file = write("Calculator.cs", CALCULATOR);
        CodeGraph graph = build(file);

        Set<String> chunkIds = new CSharpCodeChunker().chunk(file)
                .map(PxChunk::getId)
                .collect(Collectors.toSet());

        assertThat(graph.nodes())
                .allSatisfy(node -> assertThat(chunkIds)
                        .as("node %s must have a matching chunk id", node.id())
                        .contains(node.id()));
    }

    @Test
    void matchesAcceptsCsAndRejectsJava() {
        CSharpCodeGraphBuilder builder = new CSharpCodeGraphBuilder();
        assertThat(builder.matches(new File("Foo.cs"))).isTrue();
        assertThat(builder.matches(new File("Foo.java"))).isFalse();
    }

    @Test
    void beginRunClearsState() throws IOException {
        CSharpCodeGraphBuilder builder = new CSharpCodeGraphBuilder();
        builder.beginRun(tempDir);
        builder.process(write("Calculator.cs", CALCULATOR));
        assertThat(builder.build().nodes()).isNotEmpty();

        builder.beginRun(tempDir);
        assertThat(builder.build().nodes()).isEmpty();
    }

    @Test
    void partialClassNodesAreDedupedPerId() throws IOException {
        File a = write("A.cs", "namespace Acme { public partial class Split { public void One() { } } }");
        File b = write("B.cs", "namespace Acme { public partial class Split { public void Two() { } } }");

        CodeGraph graph = build(a, b);

        List<GraphNode> splitNodes = graph.nodes().stream()
                .filter(n -> n.id().equals("Acme.Split"))
                .toList();
        assertThat(splitNodes).hasSize(1);
        assertThat(nodeIds(graph)).contains(
                "Acme.Split.One()", "Acme.Split.Two()");
    }

    // ------------------------------------------------------------------
    // Phase 02: symbol resolution & structural edges
    // ------------------------------------------------------------------

    private static final String MODEL_CS =
            "namespace Acme.Model { public class User { } public class Order { } }";
    private static final String BASE_CS =
            "namespace Acme { public class BaseService { } public interface IRepo { } }";
    private static final String SERVICE_CS = """
            using Acme.Model;
            namespace Acme.Services
            {
                public class Service : BaseService, IRepo
                {
                    private User user;
                    public Service(User u) { this.user = u; }
                    public User Load(int id) { return user; }
                }
            }
            """;

    private static boolean hasEdge(CodeGraph graph, String source, String target, EdgeType type) {
        return graph.edges().stream().anyMatch(e ->
                e.source().equals(source) && e.target().equals(target) && e.type() == type);
    }

    private static List<GraphEdge> edgesOfType(CodeGraph graph, EdgeType type) {
        return graph.edges().stream().filter(e -> e.type() == type).toList();
    }

    @Test
    void resolvesBaseTypeToExtendsAndInterfacesToImplements() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Base.cs", BASE_CS),
                write("Service.cs", SERVICE_CS));

        assertThat(hasEdge(graph, "Acme.Services.Service", "Acme.BaseService", EdgeType.EXTENDS))
                .as("first base type is EXTENDS").isTrue();
        assertThat(hasEdge(graph, "Acme.Services.Service", "Acme.IRepo", EdgeType.IMPLEMENTS))
                .as("further base types are IMPLEMENTS").isTrue();
    }

    @Test
    void fieldTypesBecomeFieldEdges() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Base.cs", BASE_CS),
                write("Service.cs", SERVICE_CS));

        assertThat(hasEdge(graph, "Acme.Services.Service", "Acme.Model.User", EdgeType.FIELD)).isTrue();
    }

    @Test
    void constructorParametersBecomeParamEdgesAndPredefinedAreSkipped() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Base.cs", BASE_CS),
                write("Service.cs", SERVICE_CS));

        assertThat(hasEdge(graph,
                "Acme.Services.Service.Service(User u)", "Acme.Model.User", EdgeType.PARAM)).isTrue();
        assertThat(edgesOfType(graph, EdgeType.PARAM))
                .as("predefined parameter types must not produce edges")
                .noneMatch(e -> e.target().equals("int"));
    }

    @Test
    void methodReturnTypesBecomeReturnEdges() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Base.cs", BASE_CS),
                write("Service.cs", SERVICE_CS));

        assertThat(hasEdge(graph,
                "Acme.Services.Service.Load(int id)", "Acme.Model.User", EdgeType.RETURN)).isTrue();
        assertThat(edgesOfType(graph, EdgeType.RETURN))
                .noneMatch(e -> e.target().equals("int"));
    }

    @Test
    void interfaceInheritanceIsExtends() throws IOException {
        CodeGraph graph = build(write("Interfaces.cs",
                "namespace Acme { public interface IRepo { } public interface IChild : IRepo { } }"));

        assertThat(hasEdge(graph, "Acme.IChild", "Acme.IRepo", EdgeType.EXTENDS)).isTrue();
        assertThat(hasEdge(graph, "Acme.IChild", "Acme.IRepo", EdgeType.IMPLEMENTS)).isFalse();
    }

    @Test
    void interfaceFirstInBaseListIsImplementsNotExtends() throws IOException {
        CodeGraph graph = build(write("Listener.cs", """
                namespace Acme
                {
                    public interface IListener { void OnEvent(); }
                    public class Listener : IListener { public void OnEvent() { } }
                }
                """));

        assertThat(hasEdge(graph, "Acme.Listener", "Acme.IListener", EdgeType.IMPLEMENTS)).isTrue();
        assertThat(hasEdge(graph, "Acme.Listener", "Acme.IListener", EdgeType.EXTENDS)).isFalse();
    }

    @Test
    void baseListIsClassifiedByResolvedTargetKind() throws IOException {
        CodeGraph graph = build(write("Mixed.cs", """
                namespace Acme
                {
                    public interface IListener { void OnEvent(); }
                    public class Base { }
                    public class Mixed : IListener, Base { public void OnEvent() { } }
                }
                """));

        assertThat(hasEdge(graph, "Acme.Mixed", "Acme.IListener", EdgeType.IMPLEMENTS)).isTrue();
        assertThat(hasEdge(graph, "Acme.Mixed", "Acme.IListener", EdgeType.EXTENDS)).isFalse();
        assertThat(hasEdge(graph, "Acme.Mixed", "Acme.Base", EdgeType.EXTENDS)).isTrue();
        assertThat(hasEdge(graph, "Acme.Mixed", "Acme.Base", EdgeType.IMPLEMENTS)).isFalse();
    }

    @Test
    void namespaceAliasIsResolvedForFieldTypes() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Alias.cs", """
                        using M = Acme.Model;
                        namespace Acme.Services
                        {
                            public class AliasUser { private M.User u; }
                        }
                        """));

        assertThat(hasEdge(graph, "Acme.Services.AliasUser", "Acme.Model.User", EdgeType.FIELD)).isTrue();
    }

    @Test
    void usingStaticResolvesButProducesNoImportEdge() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Static.cs", """
                        using static Acme.Model.User;
                        namespace Acme.Services
                        {
                            public class StaticUse { private User u; }
                        }
                        """));

        assertThat(hasEdge(graph, "Acme.Services.StaticUse", "Acme.Model.User", EdgeType.FIELD)).isTrue();
        assertThat(edgesOfType(graph, EdgeType.IMPORT)).isEmpty();
    }

    @Test
    void ambiguousSimpleNameProducesNoEdge() throws IOException {
        CodeGraph graph = build(write("Ambiguous.cs", """
                namespace A { public class Thing { } }
                namespace B { public class Thing { } }
                namespace C { public class Uses { private Thing thing; } }
                """));

        assertThat(edgesOfType(graph, EdgeType.FIELD))
                .as("ambiguous Thing must not resolve")
                .noneMatch(e -> e.source().equals("C.Uses"));
    }

    @Test
    void genericTypeArgumentsBecomeGenericArgEdges() throws IOException {
        CodeGraph graph = build(
                write("Model.cs", MODEL_CS),
                write("Holder.cs", """
                        using System.Collections.Generic;
                        using Acme.Model;
                        namespace Acme.Services
                        {
                            public class Holder { private List<User> users; }
                        }
                        """));

        assertThat(hasEdge(graph, "Acme.Services.Holder", "Acme.Model.User", EdgeType.GENERIC_ARG)).isTrue();
    }

    @Test
    void projectAttributesBecomeAnnotationEdgesButExternalOnesDoNot() throws IOException {
        CodeGraph graph = build(write("Attributes.cs", """
                namespace Acme
                {
                    public class MyAttr : System.Attribute { }

                    [MyAttr]
                    public class Annotated { }

                    [ExternalAttr]
                    public class NotAnnotated { }
                }
                """));

        assertThat(hasEdge(graph, "Acme.Annotated", "Acme.MyAttr", EdgeType.ANNOTATION)).isTrue();
        assertThat(edgesOfType(graph, EdgeType.ANNOTATION))
                .as("external attributes must not resolve")
                .noneMatch(e -> e.source().equals("Acme.NotAnnotated"));
    }

    // ------------------------------------------------------------------
    // Phase 03: CALL edges (precision-first)
    // ------------------------------------------------------------------

    private static final String CALLS_CS = """
            namespace Acme
            {
                public class Helper
                {
                    public Helper() { }
                    public void Value() { }
                    public static void Static() { }
                }

                public class Base
                {
                    public void B() { }
                }

                public class Consumer : Base
                {
                    private Helper helper;

                    public void B() { }
                    public void A() { B(); }
                    public void C() { this.B(); }
                    public void D() { base.B(); }
                    public void E() { new Helper().Value(); }
                    public void F() { Helper.Static(); }
                    public void G() { Helper h = new Helper(); h.Value(); }
                    public void H() { helper.Value(); }
                    public void K() { new Helper(); }
                    public void L() { var x = new Helper(); x.Value(); }
                    public void M() { GetHelper().Value(); }
                    public Helper GetHelper() { return helper; }
                    public void N() { System.Console.WriteLine("x"); }
                }
            }
            """;

    private static boolean hasCall(CodeGraph graph, String source, String target) {
        return hasEdge(graph, source, target, EdgeType.CALL);
    }

    @Test
    void unqualifiedCallResolvesWithinContainer() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.A()", "Acme.Consumer.B()")).isTrue();
    }

    @Test
    void thisQualifiedCallResolvesWithinContainer() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.C()", "Acme.Consumer.B()")).isTrue();
    }

    @Test
    void baseQualifiedCallResolvesToBaseType() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.D()", "Acme.Base.B()")).isTrue();
    }

    @Test
    void chainedCallOnNewInstanceResolves() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.E()", "Acme.Helper.Value()")).isTrue();
    }

    @Test
    void staticTypeQualifiedCallResolves() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.F()", "Acme.Helper.Static()")).isTrue();
    }

    @Test
    void locallyTypedVariableCallResolves() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.G()", "Acme.Helper.Value()")).isTrue();
    }

    @Test
    void fieldTypedReceiverCallResolves() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.H()", "Acme.Helper.Value()")).isTrue();
    }

    @Test
    void constructorCallResolvesToConstructorNode() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.K()", "Acme.Helper.Helper()")).isTrue();
    }

    @Test
    void varTypedVariableProducesNoCall() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.L()", "Acme.Helper.Value()")).isFalse();
    }

    @Test
    void chainedCallOnMethodResultProducesNoCall() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(hasCall(graph, "Acme.Consumer.M()", "Acme.Helper.Value()")).isFalse();
    }

    @Test
    void ambiguousOverloadProducesNoCall() throws IOException {
        CodeGraph graph = build(write("Overloads.cs", """
                namespace Acme
                {
                    public class Overloaded
                    {
                        public void O(int value) { }
                        public void O(string value) { }
                        public void Caller() { O(1); }
                    }
                }
                """));

        assertThat(edgesOfType(graph, EdgeType.CALL))
                .as("overloads of equal arity are ambiguous")
                .noneMatch(e -> e.source().equals("Acme.Overloaded.Caller()"));
    }

    @Test
    void externalCallProducesNoCallEdge() throws IOException {
        CodeGraph graph = build(write("Calls.cs", CALLS_CS));
        assertThat(edgesOfType(graph, EdgeType.CALL))
                .as("external targets must not resolve")
                .noneMatch(e -> e.source().equals("Acme.Consumer.N()"));
    }
}
