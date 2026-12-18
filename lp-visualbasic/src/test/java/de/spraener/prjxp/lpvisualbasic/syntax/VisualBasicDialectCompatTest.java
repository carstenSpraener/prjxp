package de.spraener.prjxp.lpvisualbasic.syntax;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lpvisualbasic.graph.VisualBasicEdgeResolver;
import de.spraener.prjxp.lpvisualbasic.graph.VisualBasicSymbolIndex;
import de.spraener.prjxp.lpvisualbasic.graph.VisualBasicTypeResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.groups.Tuple.tuple;

/**
 * Phase 06 dialect hardening: the scanner (and, where the case is graph-level, the edge
 * resolvers) must survive real-world VB.NET <em>and</em> VBA/VB6 sources.
 *
 * <p>Covers the phase document §2: encoding/line-endings/BOM (§2.1), line continuations and
 * statement separators (§2.2), VB.NET specifics (§2.3) and VBA/VB6 specifics (§2.4). The
 * graph-level robustness cases (§2.5) and the performance envelope (§4) live in
 * {@code VisualBasicGraphHardeningTest}.
 */
public class VisualBasicDialectCompatTest {

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    // ---------------------------------------------------------------------
    // §2.1 Encoding, line endings, BOM
    // ---------------------------------------------------------------------

    @Test
    public void crlfFileYieldsIdenticalIdsAndEdgesAsItsLfTwin(@TempDir Path tmp) throws Exception {
        String lf = """
                Public Class CustomerService
                    Private counter As Integer

                    Public Function LoadCustomer(id As Integer) As String
                        Return "x"
                    End Function
                End Class
                """;
        Path lfFile = tmp.resolve("TwinLf.vb");
        Path crlfFile = tmp.resolve("TwinCrlf.vb");
        Files.writeString(lfFile, lf, StandardCharsets.UTF_8);
        Files.writeString(crlfFile, lf.replace("\n", "\r\n"), StandardCharsets.UTF_8);

        VisualBasicFileModel lfModel = scanner.scan(lfFile.toFile());
        VisualBasicFileModel crlfModel = scanner.scan(crlfFile.toFile());

        assertThat(crlfModel.moduleName()).isEqualTo(lfModel.moduleName());
        assertThat(typeIds(crlfModel)).isEqualTo(typeIds(lfModel));
        assertThat(memberIds(crlfModel)).isEqualTo(memberIds(lfModel));
        assertThat(crlfModel.headerToLine()).isEqualTo(lfModel.headerToLine());
    }

    @Test
    public void utf8BomAtStartIsStrippedBeforeScanning(@TempDir Path tmp) throws Exception {
        // the BOM sits directly in front of the Class keyword on line 1; without stripping,
        // the ^\s* anchor no longer matches and the container (and the Attribute) are missed
        Path file = tmp.resolve("Bom.vb");
        Files.writeString(file,
                "\uFEFFPublic Class BomClass\n"
                        + "    Public Sub Greet()\n"
                        + "    End Sub\n"
                        + "End Class\n",
                StandardCharsets.UTF_8);

        VisualBasicFileModel model = scanner.scan(file.toFile());

        assertThat(model.primaryType().kind())
                .as("the BOM must not hide the Class on line 1")
                .isEqualTo(VisualBasicTypeKind.CLASS);
        assertThat(model.primaryType().name()).isEqualTo("BomClass");
        assertThat(model.moduleName()).isEqualTo("BomClass");
        assertThat(model.members()).extracting(VisualBasicMember::name).containsExactly("Greet");
    }

    @Test
    public void utf8BomDoesNotHideAnAttributeVbNameOnLineOne(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("BomAttr.bas");
        Files.writeString(file,
                "\uFEFFAttribute VB_Name = \"BomModule\"\n"
                        + "Public Sub Greet()\n"
                        + "End Sub\n",
                StandardCharsets.UTF_8);

        VisualBasicFileModel model = scanner.scan(file.toFile());

        assertThat(model.moduleName())
                .as("the BOM must not hide the Attribute VB_Name on line 1")
                .isEqualTo("BomModule");
    }

    @Test
    public void utf8GermanUmlautsInIdentifiersAndStringsDoNotThrow(@TempDir Path tmp) throws Exception {
        Path file = tmp.resolve("Umlaut.vb");
        Files.writeString(file,
                "Public Class Grüße\n"
                        + "    Private übertrag As String\n"
                        + "\n"
                        + "    Public Function Straße(größe As Integer) As String\n"
                        + "        Return \"straße\"\n"
                        + "    End Function\n"
                        + "End Class\n",
                StandardCharsets.UTF_8);

        VisualBasicFileModel model = scanner.scan(file.toFile());   // must not throw
        assertThat(model.primaryType().name()).isEqualTo("Grüße");
        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).name()).isEqualTo("Straße");
    }

    // ---------------------------------------------------------------------
    // §2.2 Line continuations and statement separators
    // ---------------------------------------------------------------------

    @Test
    public void multiLineSignatureYieldsOneMemberWithTwoParamsAndReturn() {
        List<String> lines = List.of(
                "Public Class Repo",
                "    Public Function Lookup( _",
                "            id As Integer, _",
                "            name As String) As Customer",
                "        Return Nothing",
                "    End Function",
                "End Class");

        VisualBasicFileModel model = scanner.scan("Repo", lines);

        assertThat(model.members()).hasSize(1);
        VisualBasicMember member = model.members().get(0);
        assertThat(member.name()).isEqualTo("Lookup");
        assertThat(member.params()).containsExactly(
                new VisualBasicParam("id", "Integer"),
                new VisualBasicParam("name", "String"));
        assertThat(member.returnTypeName()).isEqualTo("Customer");
        // the member's coordinates stay physical line numbers (End Function is on line 5)
        assertThat(member.startLine()).isEqualTo(1);
        assertThat(member.endLine()).isEqualTo(6);
    }

    @Test
    public void underscoreFollowedByCommentStillContinuesTheLine() {
        List<String> lines = List.of(
                "Public Class Repo",
                "    Public Function Lookup( _ ' first param",
                "            id As Integer) As String",
                "        Return \"x\"",
                "    End Function",
                "End Class");

        VisualBasicFileModel model = scanner.scan("Repo", lines);

        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).params()).containsExactly(new VisualBasicParam("id", "Integer"));
        assertThat(model.members().get(0).returnTypeName()).isEqualTo("String");
    }

    @Test
    public void colonSplitsStatementsForCallExtraction() {
        List<String> statements = VisualBasicTokenizer.statements("a = 1 : b = 2");
        assertThat(statements).containsExactly("a = 1", "b = 2");
    }

    @Test
    public void underscoreInsideAnIdentifierIsNotAContinuation() {
        List<String> lines = List.of(
                "Public Class C",
                "    Sub UseVar()",
                "        Dim my_var As Integer",
                "        my_var = 1",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = scanner.scan("C", lines);

        // the body lines are separate logical lines (my_var does not continue onto the next)
        assertThat(VisualBasicTokenizer.logicalLines(lines).get(2)).isEqualTo("Dim my_var As Integer");
        assertThat(VisualBasicTokenizer.logicalLines(lines).get(3)).isEqualTo("my_var = 1");
        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).endLine()).isEqualTo(5);
    }

    // ---------------------------------------------------------------------
    // §2.3 VB.NET specifics
    // ---------------------------------------------------------------------

    @Test
    public void genericClassDeclaresBareNameAndGenericReferenceResolvesToIt() {
        VisualBasicFileModel repo = scanner.scan("Repository", List.of(
                "Public Class Repository(Of T)",
                "End Class"));
        VisualBasicFileModel customer = scanner.scan("Customer", List.of(
                "Public Class Customer",
                "End Class"));
        VisualBasicFileModel service = scanner.scan("Service", List.of(
                "Public Class Service",
                "    Private repo As Repository(Of Customer)",
                "End Class"));

        assertThat(repo.primaryType().name()).as("the (Of T) must not pollute the name").isEqualTo("Repository");

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(repo, customer, service), List.of("Repository.vb", "Customer.vb", "Service.vb"));
        List<GraphEdge> edges = new VisualBasicEdgeResolver(index, new VisualBasicTypeResolver(index)).resolve();

        String repoId = repo.primaryType().id();
        assertThat(edges)
                .as("Repository(Of Customer) must resolve to the Repository type node")
                .contains(new GraphEdge("Service.Service", repoId, EdgeType.FIELD, false));
    }

    @Test
    public void attributeAboveMemberCreatesNoSecondMemberAndKeepsDocStart() {
        List<String> lines = List.of(
                "Public Class C",
                "    <WebMethod()> _",
                "    Public Function Ping() As String",
                "        Return \"pong\"",
                "    End Function",
                "End Class");

        VisualBasicFileModel model = scanner.scan("C", lines);

        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).name()).isEqualTo("Ping");
        assertThat(model.members().get(0).docStartLine()).isEqualTo(-1);
    }

    @Test
    public void propertyGetYieldsReturnEdgeWhileLetAndSetYieldNone() {
        VisualBasicFileModel t = scanner.scan("T", List.of("Public Class T", "End Class"));
        VisualBasicFileModel c = scanner.scan("C", List.of(
                "Public Class C",
                "    Public Property Get X() As T",
                "        X = New T",
                "    End Property",
                "    Public Property Let X(ByVal v As T)",
                "        X = v",
                "    End Property",
                "    Public Property Set X(ByVal v As T)",
                "        X = v",
                "    End Property",
                "End Class"));

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(t, c), List.of("T.vb", "C.vb"));
        List<GraphEdge> edges = new VisualBasicEdgeResolver(index, new VisualBasicTypeResolver(index)).resolve();

        String tId = t.primaryType().id();
        assertThat(edges)
                .filteredOn(e -> e.type() == EdgeType.RETURN)
                .as("only the Property Get yields a RETURN edge")
                .containsExactly(new GraphEdge("C.C.X.overload1", tId, EdgeType.RETURN, false));
        assertThat(edges)
                .filteredOn(e -> e.type() == EdgeType.RETURN)
                .noneSatisfy(e -> assertThat(e.source()).isIn("C.C.X.overload2", "C.C.X.overload3"));
    }

    @Test
    public void fieldTypeCaptureKeepsTheFullDeclaredTypeText() {
        VisualBasicFileModel model = scanner.scan("C", List.of(
                "Public Class C",
                "    Private names As List(Of String)",
                "    Private lookup As Dictionary(Of String, List(Of Customer))",
                "    Private c As New Customer",
                "    Private arr As Customer()",
                "    Private n As Integer?",
                "End Class"));

        assertThat(model.primaryType().fields())
                .extracting(VisualBasicField::name, VisualBasicField::typeName)
                .containsExactly(
                        tuple("names", "List(Of String)"),
                        tuple("lookup", "Dictionary(Of String, List(Of Customer))"),
                        tuple("c", "New Customer"),
                        tuple("arr", "Customer()"),
                        tuple("n", "Integer?"));
    }

    @Test
    public void fieldWithNewInitializerYieldsAFieldEdgeToTheInitializedType() {
        VisualBasicFileModel customer = scanner.scan("Customer", List.of(
                "Public Class Customer",
                "End Class"));
        VisualBasicFileModel c = scanner.scan("C", List.of(
                "Public Class C",
                "    Private c As New Customer",
                "End Class"));

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(customer, c), List.of("Customer.vb", "C.vb"));
        List<GraphEdge> edges = new VisualBasicEdgeResolver(index, new VisualBasicTypeResolver(index)).resolve();

        assertThat(edges)
                .as("the acceptance criterion of gap 5: 'As New Customer' must yield a FIELD edge")
                .contains(new GraphEdge("C.C", "Customer.Customer", EdgeType.FIELD, false));
    }

    @Test
    public void declareFunctionAndDelegateSubProduceNoMember() {
        List<String> lines = List.of(
                "Public Class WinApi",
                "    Public Declare Function GetTickCount Lib \"kernel32\" () As Long",
                "    Public Delegate Sub Callback(ByVal x As Integer)",
                "End Class");

        VisualBasicFileModel model = scanner.scan("WinApi", lines);

        assertThat(model.members()).isEmpty();
    }

    // ---------------------------------------------------------------------
    // §2.4 VBA / VB6 specifics
    // ---------------------------------------------------------------------

    @Test
    public void attributeVbNameAfterTheFrmHeaderBlockDrivesTheModuleName() throws Exception {
        // VB6 form files put the VERSION/Begin VB.Form header block before the Attribute
        VisualBasicFileModel model = scanner.scan(fixture("Form1.frm").toFile());

        assertThat(model.moduleName()).isEqualTo("Form1");
        assertThat(model.primaryType().kind()).isEqualTo(VisualBasicTypeKind.IMPLICIT);
        assertThat(model.members()).extracting(VisualBasicMember::name).containsExactly("ShowIt");
    }

    @Test
    public void implementsInClsDeclarationsSectionYieldsImplementsEdge() {
        VisualBasicFileModel iFoo = scanner.scan("IFoo", List.of(
                "Public Interface IFoo",
                "    Function DoIt() As Boolean",
                "End Interface"));
        VisualBasicFileModel c = scanner.scan("C", List.of(
                "Public Class C",
                "    Implements IFoo",
                "    Public Function DoIt() As Boolean",
                "        DoIt = True",
                "    End Function",
                "End Class"));

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(iFoo, c), List.of("IFoo.cls", "C.cls"));
        List<GraphEdge> edges = new VisualBasicEdgeResolver(index, new VisualBasicTypeResolver(index)).resolve();

        assertThat(edges)
                .contains(new GraphEdge("C.C", "IFoo.IFoo", EdgeType.IMPLEMENTS, false));
    }

    @Test
    public void vbaPropertyPairsPrivateSubAndStaticsResolveLikeVbNet() {
        List<String> lines = List.of(
                "Attribute VB_Name = \"LegacyClass\"",
                "Public Class LegacyClass",
                "    Public Property Get Count() As Long",
                "        Count = 1",
                "    End Property",
                "    Public Property Let Count(ByVal value As Long)",
                "        Count = value",
                "    End Property",
                "    Private Sub Internal()",
                "        Static cache As Long",
                "        For i As Long = 1 To 3",
                "            cache = cache + 1",
                "        Next i",
                "    End Sub",
                "End Class");

        VisualBasicFileModel model = scanner.scan("LegacyClass", lines);

        assertThat(model.moduleName()).isEqualTo("LegacyClass");
        assertThat(model.members()).extracting(VisualBasicMember::name)
                .containsExactly("Count", "Count", "Internal");
        assertThat(model.members().get(0).kind()).isEqualTo(VisualBasicMemberKind.PROPERTY_GET);
        assertThat(model.members().get(1).kind()).isEqualTo(VisualBasicMemberKind.PROPERTY_LET);
        assertThat(model.members().get(2).kind()).isEqualTo(VisualBasicMemberKind.SUB);
    }

    @Test
    public void optionAndDefIntLinesAreHeaderLinesNotMembers() {
        List<String> lines = List.of(
                "Option Explicit",
                "Option Base 1",
                "DefInt A-Z",
                "",
                "Public Sub Greet()",
                "End Sub");

        VisualBasicFileModel model = scanner.scan("Script", lines);

        assertThat(model.members()).extracting(VisualBasicMember::name).containsExactly("Greet");
        assertThat(model.primaryType().fields()).isEmpty();
    }

    @Test
    public void basWithoutAttributeFallsBackToFileBaseName() throws Exception {
        VisualBasicFileModel model = scanner.scan(fixture("MyScript.bas").toFile());

        assertThat(model.moduleName()).as("no usable Attribute VB_Name -> file base name").isEqualTo("MyScript");
    }

    // ---------------------------------------------------------------------
    // §2.5 Robustness (scanner level; the graph level lives in the hardening test)
    // ---------------------------------------------------------------------

    @Test
    public void emptyFileYieldsAnImplicitTypeWithoutException() {
        VisualBasicFileModel model = scanner.scan("Empty", List.of());   // must not throw
        assertThat(model.primaryType().kind()).isEqualTo(VisualBasicTypeKind.IMPLICIT);
        assertThat(model.members()).isEmpty();
    }

    @Test
    public void commentOnlyFileYieldsNoMembersWithoutException() {
        VisualBasicFileModel model = scanner.scan("Comments", List.of(
                "' just a comment",
                "Rem another comment",
                ""));   // must not throw
        assertThat(model.members()).isEmpty();
    }

    @Test
    public void unclosedClassYieldsTheTypeWithoutException() {
        VisualBasicFileModel model = scanner.scan("Broken", List.of(
                "Public Class Broken",
                "    Public Sub Work()",
                "        Dim x As Integer"));   // must not throw
        assertThat(model.primaryType().name()).isEqualTo("Broken");
        assertThat(model.members()).hasSize(1);
    }

    @Test
    public void memberWithoutEndSubEndsAfterItsSignatureWithoutCrash() {
        VisualBasicFileModel model = scanner.scan("C", List.of(
                "Public Class C",
                "    Sub Broken()",
                "    End Class"));   // must not throw
        assertThat(model.members()).hasSize(1);
        assertThat(model.members().get(0).startLine()).isEqualTo(1);
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    /** Resolves a plain-text fixture under {@code fixtures/vb-hardening/} on the classpath. */
    private static Path fixture(String name) throws Exception {
        URL url = VisualBasicDialectCompatTest.class.getResource("/fixtures/vb-hardening/" + name);
        assertThat(url).as("fixture " + name).isNotNull();
        return Path.of(url.toURI());
    }

    private static List<String> typeIds(VisualBasicFileModel model) {
        return model.types().stream().map(VisualBasicType::id).collect(Collectors.toList());
    }

    private static List<String> memberIds(VisualBasicFileModel model) {
        return model.members().stream().map(m -> model.memberId(m)).collect(Collectors.toList());
    }
}
