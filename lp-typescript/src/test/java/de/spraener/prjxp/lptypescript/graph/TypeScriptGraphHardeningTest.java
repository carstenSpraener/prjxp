package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Phase 06 hardening tests for {@link TypeScriptTypeResolver} and
 * {@link TypeScriptCodeGraphBuilder}: cyclic {@code extends} termination and
 * duplicate basenames.
 */
public class TypeScriptGraphHardeningTest {

    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    // ------------------------------------------------------------------
    // Cyclic extends
    // ------------------------------------------------------------------

    @Test
    public void cyclicExtends_superTypeIdsTerminates() {
        // A extends B, B extends A (same file)
        List<String> ls = List.of(
                "class CyclicA extends CyclicB {",
                "    a(): void {",
                "    }",
                "}",
                "",
                "class CyclicB extends CyclicA {",
                "    b(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("cyclic", "cyclic.ts", ls);
        TypeScriptSourceFile src = new TypeScriptSourceFile(model, "cyclic.ts");
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(List.of(src), List.of());
        TypeScriptTypeResolver resolver = new TypeScriptTypeResolver(index, importIndex);

        assertThatCode(() -> {
            List<String> supers = resolver.superTypeIds("cyclic.CyclicA");
            // Must terminate; the cycle A→B→A is broken by the visited set
            assertThat(supers).contains("cyclic.CyclicB");
            // B's extends A is already visited → not added again
            assertThat(supers).doesNotContain("cyclic.CyclicA");
        }).doesNotThrowAnyException();
    }

    @Test
    public void cyclicExtends_buildDoesNotThrow() {
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(Path.of("src", "test", "resources"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/cyclic-extends.ts"));

        assertThatCode(builder::build).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------
    // Duplicate basenames
    // ------------------------------------------------------------------

    @Test
    public void duplicateBasenames_buildDoesNotThrow() {
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(Path.of("src", "test", "resources", "ts", "hardening"));
        // Two files with the same basename "dup" but different content
        // The module name is derived from the file name, so both get module "dup"
        // and type id "dup.Dup"
        builder.process(new java.io.File("src/test/resources/ts/hardening/dup-a.ts"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/dup-b.ts"));

        assertThatCode(builder::build).doesNotThrowAnyException();
    }

    @Test
    public void duplicateBasenames_deterministicMerge() {
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(Path.of("src", "test", "resources", "ts", "hardening"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/dup-a.ts"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/dup-b.ts"));

        var graph1 = builder.build();
        var graph2 = builder.build();

        // Idempotent: two builds yield equal graphs
        assertThat(graph1.nodes()).isEqualTo(graph2.nodes());
        assertThat(graph1.edges()).isEqualTo(graph2.edges());
    }

    // ------------------------------------------------------------------
    // Robustness: empty / comment-only / unbalanced files in the graph
    // ------------------------------------------------------------------

    @Test
    public void emptyFile_buildDoesNotThrow() {
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(Path.of("src", "test", "resources"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/empty.ts"));

        assertThatCode(builder::build).doesNotThrowAnyException();
    }

    @Test
    public void commentsOnlyFile_buildDoesNotThrow() {
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(Path.of("src", "test", "resources"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/comments-only.ts"));

        assertThatCode(builder::build).doesNotThrowAnyException();
    }

    @Test
    public void unbalancedFile_buildDoesNotThrow() {
        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();
        builder.beginRun(Path.of("src", "test", "resources"));
        builder.process(new java.io.File("src/test/resources/ts/hardening/unbalanced.ts"));

        assertThatCode(builder::build).doesNotThrowAnyException();
    }

    // ------------------------------------------------------------------
    // any / unknown / type-param in the graph (no edges)
    // ------------------------------------------------------------------

    @Test
    public void fieldOfTypeAny_noFieldEdge() {
        List<String> ls = List.of(
                "class Foo {",
                "    bar: any;",
                "    baz: string;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptSourceFile src = new TypeScriptSourceFile(model, "mod.ts");
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(List.of(src), List.of());
        TypeScriptTypeResolver resolver = new TypeScriptTypeResolver(index, importIndex);
        List<de.spraener.prjxp.common.model.GraphEdge> edges =
                new TypeScriptEdgeResolver(index, resolver).resolve();

        // "any" is a primitive → no FIELD edge for bar
        // "string" is a primitive → no FIELD edge for baz
        assertThat(edges).isEmpty();
    }

    @Test
    public void fieldOfTypeParam_noFieldEdge() {
        List<String> ls = List.of(
                "class Foo<T> {",
                "    bar: T;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptSourceFile src = new TypeScriptSourceFile(model, "mod.ts");
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(List.of(src), List.of());
        TypeScriptTypeResolver resolver = new TypeScriptTypeResolver(index, importIndex);
        List<de.spraener.prjxp.common.model.GraphEdge> edges =
                new TypeScriptEdgeResolver(index, resolver).resolve();

        // T is a type param → no FIELD edge
        assertThat(edges).isEmpty();
    }

    @Test
    public void fieldOfRealType_fieldEdge() {
        List<String> ls = List.of(
                "class Foo {",
                "    bar: Baz;",
                "}",
                "",
                "class Baz {",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptSourceFile src = new TypeScriptSourceFile(model, "mod.ts");
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(List.of(src), List.of());
        TypeScriptTypeResolver resolver = new TypeScriptTypeResolver(index, importIndex);
        List<de.spraener.prjxp.common.model.GraphEdge> edges =
                new TypeScriptEdgeResolver(index, resolver).resolve();

        // Baz is a real in-project type → FIELD edge
        assertThat(edges).isNotEmpty();
    }
}
