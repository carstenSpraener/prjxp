package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicMember;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicMemberScopeTest {

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    private VisualBasicMemberScope scopeOf(VisualBasicFileModel model, VisualBasicSymbolIndex index) {
        VisualBasicType type = model.primaryType();
        VisualBasicMember member = type.members().get(0);
        return VisualBasicMemberScope.of(model, type, member, index);
    }

    @Test
    public void enclosingTypeIdIsTheTypeId() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).enclosingTypeId()).isEqualTo("Foo.Foo");
    }

    @Test
    public void declaresParameters() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt(x As Customer, y As Integer)",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        VisualBasicMemberScope scope = scopeOf(model, index);
        assertThat(scope.declaredTypeOf("x")).contains("Customer");
        assertThat(scope.declaredTypeOf("y")).contains("Integer");
    }

    @Test
    public void declaresDimAsType() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "        Dim x As Customer",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("x")).contains("Customer");
    }

    @Test
    public void declaresDimAsNewType() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "        Dim x As New Customer",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("x")).contains("Customer");
    }

    @Test
    public void declaresDimEqualsNewType() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "        Dim x = New Customer()",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("x")).contains("Customer()");
    }

    @Test
    public void declaresForLoopVariable() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "        For i As Integer To 10",
                "        Next",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("i")).contains("Integer");
    }

    @Test
    public void looksUpOwnFields() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public cache As Customer",
                "    Public Sub DoIt()",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("cache")).contains("Customer");
    }

    @Test
    public void looksUpInheritedFields() {
        VisualBasicFileModel base = scanner.scan("Base", List.of(
                "Class Base",
                "    Public cache As Customer",
                "End Class"));
        VisualBasicFileModel derived = scanner.scan("Derived", List.of(
                "Class Derived",
                "    Inherits Base",
                "    Public Sub DoIt()",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(base, derived), List.of("Base.vb", "Derived.vb"));

        assertThat(scopeOf(derived, index).declaredTypeOf("cache")).contains("Customer");
    }

    @Test
    public void localShadowsField() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public cache As Customer",
                "    Public Sub DoIt()",
                "        Dim cache As String",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("cache")).contains("String");
    }

    @Test
    public void parameterShadowsField() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public cache As Customer",
                "    Public Sub DoIt(cache As String)",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("cache")).contains("String");
    }

    @Test
    public void skipsMultiDeclaration() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "        Dim a, b As Customer",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("a")).isEmpty();
        assertThat(scopeOf(model, index).declaredTypeOf("b")).isEmpty();
    }

    @Test
    public void unknownNameYieldsEmpty() {
        VisualBasicFileModel model = scanner.scan("Foo", List.of(
                "Class Foo",
                "    Public Sub DoIt()",
                "    End Sub",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Foo.vb"));

        assertThat(scopeOf(model, index).declaredTypeOf("nope")).isEmpty();
    }
}
