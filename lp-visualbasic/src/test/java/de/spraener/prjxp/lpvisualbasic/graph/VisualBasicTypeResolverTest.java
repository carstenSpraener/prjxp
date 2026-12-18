package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicTypeResolverTest {

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    private VisualBasicSymbolIndex index() {
        VisualBasicFileModel base = scanner.scan("BaseService", List.of(
                "Class BaseService",
                "    Sub Log()",
                "    End Sub",
                "End Class"));
        VisualBasicFileModel loader = scanner.scan("ILoader", List.of(
                "Interface ILoader",
                "    Function Load(id As Integer) As String",
                "End Interface"));
        VisualBasicFileModel customer = scanner.scan("Customer", List.of(
                "Class Customer",
                "End Class"));
        VisualBasicFileModel module = scanner.scan("LegacyModule", List.of(
                "Sub DoWork()",
                "End Sub"));
        // two files with different module names, each declaring a type named Dup
        VisualBasicFileModel dupA = scanner.scan("a", List.of(
                "Class a",
                "End Class",
                "Class Dup",
                "End Class"));
        VisualBasicFileModel dupB = scanner.scan("b", List.of(
                "Class b",
                "End Class",
                "Class Dup",
                "End Class"));
        return VisualBasicSymbolIndex.of(
                List.of(base, loader, customer, module, dupA, dupB),
                List.of("BaseService.vb", "ILoader.vb", "Customer.vb", "LegacyModule.bas", "a.vb", "b.vb"));
    }

    @Test
    public void resolvesBareNameToTypeNode() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("BaseService")).contains("BaseService.BaseService");
    }

    @Test
    public void resolvesDottedNameByLastDotCut() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("My.Ns.ILoader")).contains("ILoader.ILoader");
    }

    @Test
    public void resolvesImplicitModuleIdExactly() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("LegacyModule")).contains("LegacyModule");
    }

    @Test
    public void doesNotResolveFrameworkTypes() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("String")).isEmpty();
        assertThat(uut.resolveTypeId("System.Object")).isEmpty();
        assertThat(uut.resolveTypeId("List(Of Customer)")).isEmpty();
    }

    @Test
    public void ambiguousSimpleNameYieldsEmpty() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("Dup")).isEmpty();
    }

    @Test
    public void arraySuffixStillResolves() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("Customer()")).contains("Customer.Customer");
    }

    @Test
    public void newPrefixStillResolves() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("New Customer")).contains("Customer.Customer");
    }

    @Test
    public void nullableSuffixStillResolves() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId("Customer?")).contains("Customer.Customer");
    }

    @Test
    public void blankInputYieldsEmpty() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.resolveTypeId(null)).isEmpty();
        assertThat(uut.resolveTypeId("   ")).isEmpty();
    }

    @Test
    public void superTypeIdsFollowsTheInheritsChain() {
        VisualBasicFileModel a = scanner.scan("a", List.of(
                "Class A",
                "    Inherits B",
                "End Class"));
        VisualBasicFileModel b = scanner.scan("b", List.of(
                "Class B",
                "    Inherits C",
                "End Class"));
        VisualBasicFileModel c = scanner.scan("c", List.of(
                "Class C",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(a, b, c), List.of("a.vb", "b.vb", "c.vb"));

        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index);

        // the module name is the first container name, so the ids are A.A / B.B / C.C
        assertThat(uut.superTypeIds("A.A")).containsExactly("B.B", "C.C");
    }

    @Test
    public void superTypeIdsTerminatesOnCycle() {
        VisualBasicFileModel a = scanner.scan("a", List.of(
                "Class A",
                "    Inherits B",
                "End Class"));
        VisualBasicFileModel b = scanner.scan("b", List.of(
                "Class B",
                "    Inherits A",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(
                List.of(a, b), List.of("a.vb", "b.vb"));

        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index);

        assertThat(uut.superTypeIds("A.A")).containsExactly("B.B");
    }

    @Test
    public void superTypeIdsStopsAtUnresolvableLink() {
        VisualBasicFileModel a = scanner.scan("a", List.of(
                "Class A",
                "    Inherits System.Object",
                "End Class"));
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(a), List.of("a.vb"));

        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index);

        assertThat(uut.superTypeIds("A.A")).isEmpty();
    }

    @Test
    public void superTypeIdsOfUnknownTypeIsEmpty() {
        VisualBasicTypeResolver uut = new VisualBasicTypeResolver(index());

        assertThat(uut.superTypeIds("Nope.Nope")).isEmpty();
    }
}
