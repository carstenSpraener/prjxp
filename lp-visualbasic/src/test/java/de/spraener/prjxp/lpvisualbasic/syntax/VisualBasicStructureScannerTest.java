package de.spraener.prjxp.lpvisualbasic.syntax;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

public class VisualBasicStructureScannerTest {

    private final VisualBasicStructureScanner uut = new VisualBasicStructureScanner();

    @Test
    public void detectsClassContainerWithMembersFieldsAndIds() {
        List<String> lines = List.of(
                "Public Class CustomerService",
                "    Private counter As Integer",
                "",
                "    Public Function LoadCustomer(id As Integer) As String",
                "        Return id.ToString()",
                "    End Function",
                "End Class");

        VisualBasicFileModel model = uut.scan("CustomerService", lines);

        assertThat(model.moduleName()).isEqualTo("CustomerService");
        assertThat(model.fileBaseName()).isEqualTo("CustomerService");
        assertThat(model.types()).hasSize(1);

        VisualBasicType type = model.primaryType();
        assertThat(type.name()).isEqualTo("CustomerService");
        assertThat(type.id()).isEqualTo("CustomerService.CustomerService");
        assertThat(type.kind()).isEqualTo(VisualBasicTypeKind.CLASS);
        assertThat(type.startLine()).isEqualTo(0);
        assertThat(type.endLine()).isEqualTo(7);
        assertThat(type.inherits()).isEmpty();
        assertThat(type.implementsTypes()).isEmpty();
        assertThat(type.fields())
                .extracting(VisualBasicField::name, VisualBasicField::typeName, VisualBasicField::line)
                .containsExactly(tuple("counter", "Integer", 1));

        assertThat(model.parentId()).isEqualTo("CustomerService.CustomerService");
        assertThat(model.members()).hasSize(1);

        VisualBasicMember member = model.members().get(0);
        assertThat(member.name()).isEqualTo("LoadCustomer");
        assertThat(member.idName()).isEqualTo("LoadCustomer");
        assertThat(member.kind()).isEqualTo(VisualBasicMemberKind.FUNCTION);
        assertThat(member.startLine()).isEqualTo(3);
        assertThat(member.endLine()).isEqualTo(6);
        assertThat(member.docStartLine()).isEqualTo(-1);
        assertThat(member.params()).containsExactly(new VisualBasicParam("id", "Integer"));
        assertThat(member.returnTypeName()).isEqualTo("String");
        assertThat(model.memberId(member)).isEqualTo("CustomerService.CustomerService.LoadCustomer");
    }

    @Test
    public void detectsModuleInterfaceAndStructureKinds() {
        assertThat(uut.scan("M", List.of("Public Module M", "End Module")).primaryType().kind())
                .isEqualTo(VisualBasicTypeKind.MODULE);
        assertThat(uut.scan("I", List.of("Public Interface I", "End Interface")).primaryType().kind())
                .isEqualTo(VisualBasicTypeKind.INTERFACE);
        assertThat(uut.scan("S", List.of("Public Structure S", "End Structure")).primaryType().kind())
                .isEqualTo(VisualBasicTypeKind.STRUCTURE);
    }

    @Test
    public void usesAttributeVbNameAsModuleNameWithoutContainer() {
        List<String> lines = List.of(
                "Attribute VB_Name = \"LegacyModule\"",
                "Option Explicit",
                "",
                "Public Sub Greet(ByVal name As String)",
                "    MsgBox \"Hello \" & name",
                "End Sub");

        VisualBasicFileModel model = uut.scan("LegacyModule", lines);

        assertThat(model.moduleName()).isEqualTo("LegacyModule");
        assertThat(model.types()).hasSize(1);

        VisualBasicType type = model.primaryType();
        assertThat(type.kind()).isEqualTo(VisualBasicTypeKind.IMPLICIT);
        assertThat(type.name()).isEqualTo("LegacyModule");
        assertThat(type.id()).isEqualTo("LegacyModule");
        assertThat(type.startLine()).isEqualTo(0);
        assertThat(type.endLine()).isEqualTo(6);
        assertThat(model.parentId()).isEqualTo("LegacyModule");

        assertThat(model.members()).hasSize(1);
        VisualBasicMember member = model.members().get(0);
        assertThat(member.name()).isEqualTo("Greet");
        assertThat(member.kind()).isEqualTo(VisualBasicMemberKind.SUB);
        assertThat(member.startLine()).isEqualTo(3);
        assertThat(member.endLine()).isEqualTo(6);
        assertThat(member.params()).containsExactly(new VisualBasicParam("name", "String"));
        assertThat(member.returnTypeName()).isNull();
    }

    @Test
    public void fallsBackToFileBaseNameWithoutContainerAndAttribute() {
        VisualBasicFileModel model = uut.scan("MyScript", List.of("x = 1"));

        assertThat(model.moduleName()).isEqualTo("MyScript");
        assertThat(model.types()).hasSize(1);
        assertThat(model.primaryType().kind()).isEqualTo(VisualBasicTypeKind.IMPLICIT);
        assertThat(model.primaryType().name()).isEqualTo("MyScript");
        assertThat(model.primaryType().id()).isEqualTo("MyScript");
        assertThat(model.primaryType().startLine()).isEqualTo(0);
        assertThat(model.primaryType().endLine()).isEqualTo(1);
    }

    @Test
    public void doesNotCreateMembersFromDeclareLines() {
        List<String> lines = List.of(
                "Public Class WinApi",
                "    Public Declare Function GetTickCount Lib \"kernel32\" () As Long",
                "End Class");

        VisualBasicFileModel model = uut.scan("WinApi", lines);

        assertThat(model.members()).isEmpty();
    }

    @Test
    public void findsDocCommentStartAboveMember() {
        List<String> lines = List.of(
                "Public Class C",
                "    ' Greets the given user.",
                "    Public Sub Greet(ByVal name As String)",
                "        MsgBox \"Hello \" & name",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).docStartLine()).isEqualTo(1);
    }

    @Test
    public void findsRemDocCommentStartAboveMember() {
        List<String> lines = List.of(
                "Public Class C",
                "    Rem Greets the given user.",
                "    Public Sub Greet()",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members().get(0).docStartLine()).isEqualTo(1);
    }

    @Test
    public void toleratesBlankLinesAboveTheDocCommentBlock() {
        List<String> lines = List.of(
                "Public Class C",
                "",
                "    ' doc",
                "    Public Sub Greet()",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members().get(0).docStartLine()).isEqualTo(1);
    }

    @Test
    public void returnsMinusOneWhenNoDocCommentWasFound() {
        List<String> lines = List.of(
                "Public Class C",
                "    Dim x As Integer",
                "    Public Sub Greet()",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members().get(0).docStartLine()).isEqualTo(-1);
    }

    @Test
    public void assignsOverloadIdsForPropertyGetAndLetCollision() {
        List<String> lines = List.of(
                "Public Class C",
                "    Property Get X() As Integer",
                "        X = 1",
                "    End Property",
                "    Property Let X(ByVal value As Integer)",
                "        X = value",
                "    End Property",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members()).hasSize(2);
        assertThat(model.members().get(0).name()).isEqualTo("X");
        assertThat(model.members().get(0).idName()).isEqualTo("X.overload1");
        assertThat(model.members().get(0).kind()).isEqualTo(VisualBasicMemberKind.PROPERTY_GET);
        assertThat(model.members().get(0).returnTypeName()).isEqualTo("Integer");
        assertThat(model.members().get(1).idName()).isEqualTo("X.overload2");
        assertThat(model.members().get(1).kind()).isEqualTo(VisualBasicMemberKind.PROPERTY_LET);
        assertThat(model.members().get(1).returnTypeName()).isNull();
        assertThat(model.memberId(model.members().get(0))).isEqualTo("C.C.X.overload1");
    }

    @Test
    public void detectsBarePropertyAndPropertySetKinds() {
        VisualBasicFileModel bare = uut.scan("C", List.of(
                "Public Class C",
                "    Property Y As Integer",
                "End Class"));
        assertThat(bare.members()).hasSize(1);
        assertThat(bare.members().get(0).kind()).isEqualTo(VisualBasicMemberKind.PROPERTY);
        assertThat(bare.members().get(0).returnTypeName()).isEqualTo("Integer");

        VisualBasicFileModel setter = uut.scan("C", List.of(
                "Public Class C",
                "    Property Set Z(ByVal value As Integer)",
                "        Z = value",
                "    End Property",
                "End Class"));
        assertThat(setter.members()).hasSize(1);
        assertThat(setter.members().get(0).kind()).isEqualTo(VisualBasicMemberKind.PROPERTY_SET);
        assertThat(setter.members().get(0).returnTypeName()).isNull();
    }

    @Test
    public void memberWithoutEndMarkerEndsAfterItsSignature() {
        List<String> lines = List.of(
                "Public Class C",
                "    Sub Broken()",
                "    End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).startLine()).isEqualTo(1);
        assertThat(model.members().get(0).endLine()).isEqualTo(2);
    }

    @Test
    public void containerWithoutEndMarkerExtendsToEof() {
        List<String> lines = List.of(
                "Public Class C",
                "    Sub DoWork()",
                "    End Sub");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.primaryType().startLine()).isEqualTo(0);
        assertThat(model.primaryType().endLine()).isEqualTo(3);
    }

    @Test
    public void twoContainersInOneFileYieldTwoTypesWithOwnMembersAndIds() {
        List<String> lines = List.of(
                "Public Class A",
                "    Sub Foo()",
                "    End Sub",
                "End Class",
                "Public Class B",
                "    Sub Bar()",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("A", lines);

        assertThat(model.moduleName()).isEqualTo("A");
        assertThat(model.types()).hasSize(2);
        assertThat(model.types().get(0).name()).isEqualTo("A");
        assertThat(model.types().get(0).id()).isEqualTo("A.A");
        assertThat(model.types().get(1).name()).isEqualTo("B");
        assertThat(model.types().get(1).id()).isEqualTo("A.B");
        assertThat(model.types().get(1).kind()).isEqualTo(VisualBasicTypeKind.CLASS);

        // the primary type carries the whole-file member scan (chunker semantics);
        // the second type carries the members inside its own range
        assertThat(model.types().get(0).members())
                .extracting(VisualBasicMember::name)
                .containsExactly("Foo", "Bar");
        assertThat(model.types().get(1).members())
                .extracting(VisualBasicMember::name)
                .containsExactly("Bar");

        assertThat(model.primaryType()).isSameAs(model.types().get(0));
        assertThat(model.members())
                .extracting(VisualBasicMember::name)
                .containsExactly("Foo", "Bar");
        assertThat(model.parentId()).isEqualTo("A.A");
    }

    @Test
    public void detectsFieldsAtTypeLevelSkippingMemberBodies() {
        List<String> lines = List.of(
                "Public Class C",
                "    Private counter As Integer",
                "    Public Const Max As Integer = 10",
                "    Sub Foo()",
                "        Dim local As Integer",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.primaryType().fields())
                .extracting(VisualBasicField::name, VisualBasicField::typeName, VisualBasicField::line)
                .containsExactly(
                        tuple("counter", "Integer", 1),
                        tuple("Max", "Integer", 2));
    }

    @Test
    public void detectsInheritsAndImplementsLists() {
        List<String> lines = List.of(
                "Public Class Derived",
                "    Inherits Base",
                "    Implements IFoo, IBar",
                "End Class");

        VisualBasicFileModel model = uut.scan("Derived", lines);

        assertThat(model.primaryType().inherits()).containsExactly("Base");
        assertThat(model.primaryType().implementsTypes()).containsExactly("IFoo", "IBar");
    }

    @Test
    public void parsesParamsWithModifiersAndWithoutType() {
        List<String> lines = List.of(
                "Public Class C",
                "    Sub Greet(ByVal name As String, count)",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = uut.scan("C", lines);

        assertThat(model.members().get(0).params())
                .containsExactly(
                        new VisualBasicParam("name", "String"),
                        new VisualBasicParam("count", null));
    }

    @Test
    public void computesHeaderToLineForLeadingHeaderLines() {
        List<String> lines = List.of(
                "Attribute VB_Name = \"LegacyModule\"",
                "Option Explicit",
                "",
                "Public Sub Greet()",
                "End Sub");

        VisualBasicFileModel model = uut.scan("LegacyModule", lines);

        assertThat(model.headerToLine()).isEqualTo(3);
    }

    @Test
    public void headerToLineIsZeroWhenFileStartsWithCode() {
        List<String> lines = List.of(
                "Public Class C",
                "End Class");

        assertThat(uut.scan("C", lines).headerToLine()).isEqualTo(0);
    }
}
