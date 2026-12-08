package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

public class VisualBasicSymbolIndexTest {

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    @Test
    public void typeAndMemberIdsEqualTheChunkerIds() {
        VisualBasicFileModel model = customerService();

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("CustomerService.vb"));

        assertThat(index.types()).hasSize(1);
        assertThat(index.types().get(0).type().id()).isEqualTo("CustomerService.CustomerService");
        assertThat(index.members()).extracting(VisualBasicMemberEntry::nodeId)
                .containsExactly(
                        "CustomerService.CustomerService.LoadCustomer",
                        "CustomerService.CustomerService.ResetCounter");
    }

    @Test
    public void mergesPartialClassIntoOneTypeWithBothMembers() {
        VisualBasicFileModel designer = form1Designer();
        VisualBasicFileModel form1 = form1();

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(designer, form1), List.of("Form1.Designer.vb", "Form1.vb"));

        assertThat(index.types()).hasSize(1);
        assertThat(index.types().get(0).type().id()).isEqualTo("Form1.Form1");
        // the first declaration (by sorted relFile) keeps its relFile
        assertThat(index.types().get(0).relFile()).isEqualTo("Form1.Designer.vb");
        assertThat(index.members()).extracting(VisualBasicMemberEntry::nodeId)
                .containsExactly("Form1.Form1.InitializeComponent", "Form1.Form1.ShowIt");
        // each member keeps the file it was declared in
        assertThat(index.members())
                .extracting(VisualBasicMemberEntry::nodeId, VisualBasicMemberEntry::relFile)
                .containsExactly(
                        tuple("Form1.Form1.InitializeComponent", "Form1.Designer.vb"),
                        tuple("Form1.Form1.ShowIt", "Form1.vb"));
    }

    @Test
    public void dropsDuplicateMemberNodeIdKeepingTheFirst() {
        VisualBasicFileModel a = scanner.scan("Dup", List.of(
                "Class Dup", "    Sub Foo()", "    End Sub", "End Class"));
        VisualBasicFileModel b = scanner.scan("Dup2", List.of(
                "Class Dup", "    Sub Foo()", "    End Sub", "End Class"));

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(a, b), List.of("a.vb", "b.vb"));

        assertThat(index.types()).hasSize(1);
        assertThat(index.types().get(0).type().id()).isEqualTo("Dup.Dup");
        assertThat(index.members()).hasSize(1);
        assertThat(index.members().get(0).nodeId()).isEqualTo("Dup.Dup.Foo");
        assertThat(index.members().get(0).relFile()).isEqualTo("a.vb");
    }

    @Test
    public void orderingIsStableRegardlessOfInputOrder() {
        VisualBasicFileModel cs = customerService();
        VisualBasicFileModel designer = form1Designer();
        VisualBasicFileModel form1 = form1();

        VisualBasicSymbolIndex index1 = VisualBasicSymbolIndex.of(
                List.of(cs, designer, form1), List.of("CustomerService.vb", "Form1.Designer.vb", "Form1.vb"));
        VisualBasicSymbolIndex index2 = VisualBasicSymbolIndex.of(
                List.of(form1, designer, cs), List.of("Form1.vb", "Form1.Designer.vb", "CustomerService.vb"));

        List<String> typeIds1 = index1.types().stream().map(e -> e.type().id()).toList();
        List<String> typeIds2 = index2.types().stream().map(e -> e.type().id()).toList();
        assertThat(typeIds1).isEqualTo(typeIds2)
                .containsExactly("CustomerService.CustomerService", "Form1.Form1");

        List<String> memberIds1 = index1.members().stream().map(VisualBasicMemberEntry::nodeId).toList();
        List<String> memberIds2 = index2.members().stream().map(VisualBasicMemberEntry::nodeId).toList();
        assertThat(memberIds1).isEqualTo(memberIds2)
                .containsExactly(
                        "CustomerService.CustomerService.LoadCustomer",
                        "CustomerService.CustomerService.ResetCounter",
                        "Form1.Form1.InitializeComponent",
                        "Form1.Form1.ShowIt");
    }

    @Test
    public void exposesQueryMaps() {
        VisualBasicFileModel model = customerService();

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("CustomerService.vb"));

        assertThat(index.membersByTypeId()).containsKey("CustomerService.CustomerService");
        assertThat(index.membersByTypeId().get("CustomerService.CustomerService")).hasSize(2);
        assertThat(index.membersBySimpleName()).containsKey("loadcustomer");
        assertThat(index.membersBySimpleName()).containsKey("resetcounter");
        assertThat(index.typesBySimpleName()).containsKey("customerservice");
        assertThat(index.fieldsByTypeId())
                .containsEntry("CustomerService.CustomerService", Map.of("counter", "Integer"));
        assertThat(index.typeById("CustomerService.CustomerService")).isPresent();
        assertThat(index.typeById("Nope")).isEmpty();
        assertThat(index.hints()).isEqualTo(VisualBasicProjectHints.empty());
    }

    @Test
    public void carriesTheGivenHints() {
        VisualBasicFileModel model = customerService();
        VisualBasicProjectHints hints = new VisualBasicProjectHints("Foo", List.of("CustomerService.vb"));

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("CustomerService.vb"), hints);

        assertThat(index.hints()).isEqualTo(hints);
    }

    @Test
    public void emptyInputYieldsEmptyIndex() {
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(), List.of());

        assertThat(index.types()).isEmpty();
        assertThat(index.members()).isEmpty();
        assertThat(index.membersByTypeId()).isEmpty();
        assertThat(index.membersBySimpleName()).isEmpty();
        assertThat(index.typesBySimpleName()).isEmpty();
        assertThat(index.fieldsByTypeId()).isEmpty();
        assertThat(index.typeById("x")).isEmpty();
    }

    private VisualBasicFileModel customerService() {
        return scanner.scan("CustomerService", List.of(
                "Class CustomerService",
                "    Private counter As Integer",
                "",
                "    Function LoadCustomer(id As Integer) As String",
                "        Return \"customer\"",
                "    End Function",
                "",
                "    Private Sub ResetCounter()",
                "        counter = 0",
                "    End Sub",
                "End Class"));
    }

    private VisualBasicFileModel form1Designer() {
        return scanner.scan("Form1.Designer", List.of(
                "Partial Class Form1",
                "    Private Sub InitializeComponent()",
                "    End Sub",
                "End Class"));
    }

    private VisualBasicFileModel form1() {
        return scanner.scan("Form1", List.of(
                "Partial Class Form1",
                "    Public Sub ShowIt()",
                "    End Sub",
                "End Class"));
    }
}
