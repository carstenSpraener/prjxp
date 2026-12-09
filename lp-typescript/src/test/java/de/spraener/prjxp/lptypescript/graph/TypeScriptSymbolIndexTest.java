package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMember;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptType;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptSymbolIndex}: the merge rules (types by id, members and
 * functions by largest line span) and the deterministic output order.
 */
public class TypeScriptSymbolIndexTest {

    // ------------------------------------------------------------------
    // Model builders (the Phase-01 records are public; no scanner needed)
    // ------------------------------------------------------------------

    private static TypeScriptMember member(String id, String name, int startLine, int endLine) {
        return new TypeScriptMember(name, id, startLine, endLine, -1);
    }

    private static TypeScriptType type(String id, String name, int startLine, int endLine,
                                       TypeScriptMember... members) {
        return new TypeScriptType(name, id, startLine, endLine, List.of(members));
    }

    private static TypeScriptFunction function(String id, String name, int startLine, int endLine) {
        return new TypeScriptFunction(name, id, startLine, endLine, -1);
    }

    private static TypeScriptFileModel model(String moduleName, TypeScriptType... types) {
        return new TypeScriptFileModel(moduleName + ".ts", moduleName, List.of(), -1, 0,
                List.of(types), List.of());
    }

    private static TypeScriptFileModel modelWithFunctions(String moduleName, TypeScriptFunction... functions) {
        return new TypeScriptFileModel(moduleName + ".ts", moduleName, List.of(), -1, 0,
                List.of(), List.of(functions));
    }

    private static TypeScriptSourceFile source(String relFile, TypeScriptFileModel model) {
        return new TypeScriptSourceFile(model, relFile);
    }

    // ------------------------------------------------------------------
    // Type merge
    // ------------------------------------------------------------------

    @Test
    public void twoSourcesSameTypeId_mergeToOneType_firstRelFile_membersConcatenated() {
        TypeScriptSourceFile srcA = source("src/utils.ts",
                model("utils",
                        type("utils.Helper", "Helper", 0, 10,
                                member("utils.Helper.a", "a", 1, 2),
                                member("utils.Helper.b", "b", 3, 4))));
        TypeScriptSourceFile srcB = source("lib/utils.ts",
                model("utils",
                        type("utils.Helper", "Helper", 0, 12,
                                member("utils.Helper.b", "b", 5, 10),
                                member("utils.Helper.c", "c", 11, 12))));

        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(srcA, srcB));

        assertThat(index.types()).hasSize(1);
        TypeScriptTypeEntry merged = index.types().get(0);
        assertThat(merged.type().id()).isEqualTo("utils.Helper");
        assertThat(merged.relFile()).isEqualTo("src/utils.ts");   // first occurrence wins
        assertThat(merged.type().members()).extracting(TypeScriptMember::id)
                .containsExactly("utils.Helper.a", "utils.Helper.b", "utils.Helper.c");

        assertThat(index.members()).extracting(TypeScriptMemberEntry::nodeId)
                .containsExactly("utils.Helper.a", "utils.Helper.b", "utils.Helper.c");
        // b: the 5-line declaration from lib/ wins over the 1-line one from src/
        TypeScriptMemberEntry b = index.members().get(1);
        assertThat(b.member().startLine()).isEqualTo(5);
        assertThat(b.member().endLine()).isEqualTo(10);
        assertThat(b.typeId()).isEqualTo("utils.Helper");
        assertThat(b.relFile()).isEqualTo("lib/utils.ts");
    }

    @Test
    public void typeById_returnsMergedType_orEmpty() {
        TypeScriptSourceFile src = source("src/utils.ts",
                model("utils", type("utils.Helper", "Helper", 0, 5,
                        member("utils.Helper.a", "a", 1, 2))));

        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));

        assertThat(index.typeById("utils.Helper")).isPresent();
        assertThat(index.typeById("utils.Helper").orElseThrow().relFile()).isEqualTo("src/utils.ts");
        assertThat(index.typeById("utils.Other")).isEmpty();
    }

    // ------------------------------------------------------------------
    // Member merge (largest span wins, tie -> earlier)
    // ------------------------------------------------------------------

    @Test
    public void memberDuplicate_largerSpanWins() {
        // Overload: 1-line signature + 5-line implementation -> the implementation wins
        TypeScriptSourceFile src = source("m.ts",
                model("m", type("m.T", "T", 0, 10,
                        member("m.T.foo", "foo", 1, 2),
                        member("m.T.foo", "foo", 3, 8))));

        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));

        assertThat(index.members()).hasSize(1);
        TypeScriptMemberEntry winner = index.members().get(0);
        assertThat(winner.nodeId()).isEqualTo("m.T.foo");
        assertThat(winner.member().startLine()).isEqualTo(3);
        assertThat(winner.member().endLine()).isEqualTo(8);
    }

    @Test
    public void memberDuplicate_sameSpan_earlierWins() {
        TypeScriptSourceFile src = source("m.ts",
                model("m", type("m.T", "T", 0, 12,
                        member("m.T.foo", "foo", 1, 5),
                        member("m.T.foo", "foo", 6, 10))));

        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(src));

        assertThat(index.members()).hasSize(1);
        assertThat(index.members().get(0).member().startLine()).isEqualTo(1);
    }

    // ------------------------------------------------------------------
    // Function merge
    // ------------------------------------------------------------------

    @Test
    public void functionDuplicate_largerSpanWins_modelOrderKept() {
        TypeScriptSourceFile srcA = source("src/m.ts",
                modelWithFunctions("m", function("m.f", "f", 0, 1)));
        TypeScriptSourceFile srcB = source("lib/m.ts",
                modelWithFunctions("m", function("m.f", "f", 2, 9), function("m.g", "g", 10, 11)));

        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of(srcA, srcB));

        assertThat(index.functions()).extracting(e -> e.function().id())
                .containsExactly("m.f", "m.g");
        TypeScriptFunctionEntry f = index.functions().get(0);
        assertThat(f.function().startLine()).isEqualTo(2);   // 7-line span beats the 1-line one
        assertThat(f.relFile()).isEqualTo("lib/m.ts");
    }

    // ------------------------------------------------------------------
    // Determinism + empty input
    // ------------------------------------------------------------------

    @Test
    public void of_isDeterministic() {
        TypeScriptSourceFile srcA = source("src/utils.ts",
                model("utils", type("utils.Helper", "Helper", 0, 10,
                        member("utils.Helper.a", "a", 1, 2))));
        TypeScriptSourceFile srcB = source("lib/utils.ts",
                model("utils", type("utils.Helper", "Helper", 0, 12,
                        member("utils.Helper.b", "b", 5, 10))));
        List<TypeScriptSourceFile> sources = List.of(srcA, srcB);

        TypeScriptSymbolIndex first = TypeScriptSymbolIndex.of(sources);
        TypeScriptSymbolIndex second = TypeScriptSymbolIndex.of(sources);

        assertThat(first.types()).isEqualTo(second.types());
        assertThat(first.members()).isEqualTo(second.members());
        assertThat(first.functions()).isEqualTo(second.functions());
        assertThat(first.sources()).isEqualTo(second.sources());
    }

    @Test
    public void emptySources_emptyIndex() {
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(List.of());

        assertThat(index.sources()).isEmpty();
        assertThat(index.types()).isEmpty();
        assertThat(index.members()).isEmpty();
        assertThat(index.functions()).isEmpty();
        assertThat(index.typeById("anything")).isEmpty();
    }
}
