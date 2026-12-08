package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

public class VisualBasicEdgeResolverTest {

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    private VisualBasicSymbolIndex index() {
        VisualBasicFileModel base = scanner.scan("BaseService", List.of(
                "Class BaseService",
                "    Protected Sub Log(msg As String)",
                "    End Sub",
                "End Class"));
        VisualBasicFileModel loader = scanner.scan("ILoader", List.of(
                "Interface ILoader",
                "    Function Load(id As Integer) As String",
                "End Interface"));
        VisualBasicFileModel customer = scanner.scan("Customer", List.of(
                "Class Customer",
                "    Public Name As String",
                "",
                "    Public Function Greet(other As Customer) As String",
                "        Return Name",
                "    End Function",
                "End Class"));
        VisualBasicFileModel service = scanner.scan("CustomerService", List.of(
                "Class CustomerService",
                "    Inherits BaseService",
                "    Implements ILoader",
                "",
                "    Private counter As Integer",
                "    Private cache As BaseService",
                "",
                "    Function LoadCustomer(id As Integer) As String",
                "        Return \"customer\"",
                "    End Function",
                "",
                "    Private Sub ResetCounter()",
                "        counter = 0",
                "    End Sub",
                "",
                "    Public Function Load(id As Integer) As CustomerService",
                "        Return Me",
                "    End Function",
                "End Class"));
        VisualBasicFileModel external = scanner.scan("External", List.of(
                "Class External",
                "    Inherits System.Object",
                "",
                "    Private names As List(Of String)",
                "",
                "    Public Function Echo(text As String) As String",
                "        Return text",
                "    End Function",
                "End Class"));
        return VisualBasicSymbolIndex.of(
                List.of(base, loader, customer, service, external),
                List.of("BaseService.vb", "ILoader.vb", "Customer.vb", "CustomerService.vb", "External.vb"));
    }

    private VisualBasicEdgeResolver uut() {
        return new VisualBasicEdgeResolver(index(), new VisualBasicTypeResolver(index()));
    }

    @Test
    public void producesExtendsEdgeForInherits() {
        assertThat(uut().resolve())
                .contains(new GraphEdge("CustomerService.CustomerService", "BaseService.BaseService", EdgeType.EXTENDS, false));
    }

    @Test
    public void producesNoEdgeForFrameworkBaseType() {
        assertThat(uut().resolve())
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("External.External"));
    }

    @Test
    public void producesImplementsEdge() {
        assertThat(uut().resolve())
                .contains(new GraphEdge("CustomerService.CustomerService", "ILoader.ILoader", EdgeType.IMPLEMENTS, false));
    }

    @Test
    public void producesFieldEdgeForProjectType() {
        assertThat(uut().resolve())
                .contains(new GraphEdge("CustomerService.CustomerService", "BaseService.BaseService", EdgeType.FIELD, false));
    }

    @Test
    public void producesNoFieldEdgeForFrameworkGeneric() {
        assertThat(uut().resolve())
                .filteredOn(edge -> edge.type() == EdgeType.FIELD)
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("External.External"));
    }

    @Test
    public void producesParamEdgeForProjectTypedParam() {
        assertThat(uut().resolve())
                .contains(new GraphEdge("Customer.Customer.Greet", "Customer.Customer", EdgeType.PARAM, false));
    }

    @Test
    public void producesNoParamEdgeForFrameworkTypedParam() {
        assertThat(uut().resolve())
                .filteredOn(edge -> edge.type() == EdgeType.PARAM)
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("CustomerService.CustomerService.LoadCustomer"));
    }

    @Test
    public void producesReturnEdgeForProjectTypedReturn() {
        assertThat(uut().resolve())
                .contains(new GraphEdge("CustomerService.CustomerService.Load", "CustomerService.CustomerService", EdgeType.RETURN, false));
    }

    @Test
    public void producesNoReturnEdgeForSub() {
        assertThat(uut().resolve())
                .filteredOn(edge -> edge.type() == EdgeType.RETURN)
                .noneSatisfy(edge -> assertThat(edge.source()).isEqualTo("CustomerService.CustomerService.ResetCounter"));
    }

    @Test
    public void selfExtendsProducesNoEdge() {
        VisualBasicFileModel foo = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Inherits Foo",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(foo), List.of("Foo.vb"));
        VisualBasicEdgeResolver uut = new VisualBasicEdgeResolver(index, new VisualBasicTypeResolver(index));

        assertThat(uut.resolve()).isEmpty();
    }

    @Test
    public void collapsesDuplicateEdges() {
        VisualBasicFileModel model = scanner.scan("Holder", List.of(
                "Class Holder",
                "    Private a As Customer",
                "    Private b As Customer",
                "End Class"));
        VisualBasicFileModel customer = scanner.scan("Customer", List.of(
                "Class Customer",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(model, customer), List.of("Holder.vb", "Customer.vb"));
        VisualBasicEdgeResolver uut = new VisualBasicEdgeResolver(index, new VisualBasicTypeResolver(index));

        assertThat(uut.resolve())
                .containsExactly(new GraphEdge("Holder.Holder", "Customer.Customer", EdgeType.FIELD, false));
    }

    @Test
    public void resolvesExactlyTheExpectedEdgesSortedByTypeSourceTarget() {
        List<GraphEdge> edges = uut().resolve();

        assertThat(edges)
                .extracting(GraphEdge::type, GraphEdge::source, GraphEdge::target)
                .containsExactly(
                        tuple(EdgeType.EXTENDS, "CustomerService.CustomerService", "BaseService.BaseService"),
                        tuple(EdgeType.IMPLEMENTS, "CustomerService.CustomerService", "ILoader.ILoader"),
                        tuple(EdgeType.FIELD, "CustomerService.CustomerService", "BaseService.BaseService"),
                        tuple(EdgeType.PARAM, "Customer.Customer.Greet", "Customer.Customer"),
                        tuple(EdgeType.RETURN, "CustomerService.CustomerService.Load", "CustomerService.CustomerService"));
        assertThat(edges).allSatisfy(edge -> assertThat(edge.external()).isFalse());
    }
}
