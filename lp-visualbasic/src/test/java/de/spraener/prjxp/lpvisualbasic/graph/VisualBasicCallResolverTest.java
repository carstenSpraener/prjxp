package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.net.URL;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicCallResolverTest {

    private static final List<String> FIXTURE_FILES = List.of(
            "ILoader.vb", "BaseService.vb", "Customer.vb", "CustomerService.vb",
            "VbaModule.bas", "VbaHelper.cls", "Ambiguous.vb");

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    private VisualBasicSymbolIndex index() throws Exception {
        URL url = getClass().getResource("/fixtures/vb-graph-calls");
        assertThat(url).as("fixture dir /fixtures/vb-graph-calls").isNotNull();
        Path dir = Path.of(url.toURI());
        List<VisualBasicFileModel> models = new ArrayList<>();
        List<String> relFiles = new ArrayList<>();
        for (String name : FIXTURE_FILES) {
            models.add(scanner.scan(new File(dir.toFile(), name)));
            relFiles.add(name);
        }
        return VisualBasicSymbolIndex.of(models, relFiles);
    }

    private VisualBasicCallResolver uut() throws Exception {
        VisualBasicSymbolIndex index = index();
        return new VisualBasicCallResolver(index, new VisualBasicTypeResolver(index));
    }

    @Test
    public void stage1MeAndMyBaseResolveToTheInheritedMember() throws Exception {
        assertThat(uut().resolve()).contains(
                new GraphEdge("CustomerService.CustomerService.Load", "BaseService.BaseService.Log", EdgeType.CALL, false));
    }

    @Test
    public void stage2ReceiverIdentifierResolvesToTheDeclaredType() throws Exception {
        assertThat(uut().resolve()).contains(
                new GraphEdge("CustomerService.CustomerService.Load", "Customer.Customer.Save", EdgeType.CALL, false));
    }

    @Test
    public void stage3UnqualifiedResolvesOwnAndInheritedMembers() throws Exception {
        assertThat(uut().resolve()).contains(
                new GraphEdge("CustomerService.CustomerService.Load", "CustomerService.CustomerService.Helper", EdgeType.CALL, false),
                new GraphEdge("CustomerService.CustomerService.Load", "BaseService.BaseService.Reset", EdgeType.CALL, false));
    }

    @Test
    public void stage4ConstructorPointsAtTheTypeNode() throws Exception {
        assertThat(uut().resolve()).contains(
                new GraphEdge("CustomerService.CustomerService.Load", "Customer.Customer", EdgeType.CALL, false));
    }

    @Test
    public void stage5WithRelativeResolvesLikeTheReceiver() throws Exception {
        assertThat(uut().resolve()).contains(
                new GraphEdge("CustomerService.CustomerService.Load", "Customer.Customer.Save", EdgeType.CALL, false));
    }

    @Test
    public void vbaParenlessTypedAndBareCallsResolve() throws Exception {
        assertThat(uut().resolve()).contains(
                new GraphEdge("VbaModule.Main", "VbaHelper", EdgeType.CALL, false),
                new GraphEdge("VbaModule.Main", "VbaHelper.Run", EdgeType.CALL, false),
                new GraphEdge("VbaModule.Main", "VbaModule.Helper", EdgeType.CALL, false));
    }

    @Test
    public void objectReceiverSelfCallAndOverloadProduceNoEdge() throws Exception {
        List<GraphEdge> edges = uut().resolve();
        // obj.ToString() (Object receiver) and DoIt() (self call)
        assertThat(edges).noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("CustomerService.CustomerService.DoIt"));
        // Over(1) (ambiguous overload)
        assertThat(edges).noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("CustomerService.CustomerService.CallOver"));
    }

    @Test
    public void ambiguousUnqualifiedNameProducesNoEdge() throws Exception {
        // Ping() is declared in two types -> ambiguous -> no edge
        assertThat(uut().resolve())
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("Alpha.Caller.DoIt"));
    }

    @Test
    public void frameworkAndStringAndCommentProduceNoEdge() throws Exception {
        List<GraphEdge> edges = uut().resolve();
        // id.ToString() (framework), "Foo()" (string), ' Save() (comment)
        assertThat(edges).noneSatisfy(edge -> assertThat(edge.target()).contains("ToString"));
        assertThat(edges).noneSatisfy(edge -> assertThat(edge.target()).contains("Foo"));
        assertThat(edges).noneSatisfy(edge -> assertThat(edge.target()).contains("Save()"));
    }

    @Test
    public void everyEdgeIsInternal() throws Exception {
        assertThat(uut().resolve()).allSatisfy(edge -> {
            assertThat(edge.type()).isEqualTo(EdgeType.CALL);
            assertThat(edge.external()).isFalse();
        });
    }

    @Test
    public void resolvesExactlyTheExpectedEdges() throws Exception {
        assertThat(uut().resolve())
                .extracting(GraphEdge::source, GraphEdge::target)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("CustomerService.CustomerService.Load", "BaseService.BaseService.Log"),
                        org.assertj.core.groups.Tuple.tuple("CustomerService.CustomerService.Load", "BaseService.BaseService.Reset"),
                        org.assertj.core.groups.Tuple.tuple("CustomerService.CustomerService.Load", "Customer.Customer"),
                        org.assertj.core.groups.Tuple.tuple("CustomerService.CustomerService.Load", "Customer.Customer.Save"),
                        org.assertj.core.groups.Tuple.tuple("CustomerService.CustomerService.Load", "CustomerService.CustomerService.Helper"),
                        org.assertj.core.groups.Tuple.tuple("VbaModule.Main", "VbaHelper"),
                        org.assertj.core.groups.Tuple.tuple("VbaModule.Main", "VbaHelper.Run"),
                        org.assertj.core.groups.Tuple.tuple("VbaModule.Main", "VbaModule.Helper"));
    }
}
