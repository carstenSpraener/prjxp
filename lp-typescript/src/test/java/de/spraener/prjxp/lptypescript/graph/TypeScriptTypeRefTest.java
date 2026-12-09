package de.spraener.prjxp.lptypescript.graph;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptTypeRef}: the raw type-text parser (unions, intersections,
 * arrays, generics, modifiers, qualifiers) and the discard rules (primitives, literals,
 * function/object/tuple types, {@code typeof}/{@code infer}).
 */
public class TypeScriptTypeRefTest {

    // ------------------------------------------------------------------
    // Blank input
    // ------------------------------------------------------------------

    @Test
    public void nullOrBlank_yieldsEmptyList() {
        assertThat(TypeScriptTypeRef.parse(null)).isEmpty();
        assertThat(TypeScriptTypeRef.parse("")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("   ")).isEmpty();
    }

    // ------------------------------------------------------------------
    // Unions and intersections
    // ------------------------------------------------------------------

    @Test
    public void union_yieldsOneRefPerPart() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("A | B");

        assertThat(refs).hasSize(2);
        assertThat(refs.get(0).baseName()).isEqualTo("A");
        assertThat(refs.get(0).rawText()).isEqualTo("A");
        assertThat(refs.get(1).baseName()).isEqualTo("B");
    }

    @Test
    public void intersection_yieldsOneRefPerPart() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("A & B");

        assertThat(refs).extracting(TypeScriptTypeRef::baseName).containsExactly("A", "B");
    }

    @Test
    public void unionWithGenericPart_staysOnePart() {
        // the | inside <...> is not a top-level union separator
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Map<string, number> | null");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Map");
    }

    // ------------------------------------------------------------------
    // Arrays
    // ------------------------------------------------------------------

    @Test
    public void arraySuffix_yieldsBaseName() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("T[]");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("T");
        assertThat(refs.get(0).rawText()).isEqualTo("T[]");
    }

    @Test
    public void multiDimensionalArray_yieldsBaseName() {
        assertThat(TypeScriptTypeRef.parse("T[][]")).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("T");
    }

    @Test
    public void arrayGeneric_yieldsElementRef() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Array<Foo>");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
    }

    @Test
    public void promiseWithArrayGeneric_yieldsPromiseWithFooArg() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Promise<Foo[]>");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Promise");
        assertThat(refs.get(0).genericArgs()).hasSize(1);
        assertThat(refs.get(0).genericArgs().get(0).baseName()).isEqualTo("Foo");
    }

    // ------------------------------------------------------------------
    // Type modifiers
    // ------------------------------------------------------------------

    @Test
    public void keyof_yieldsBaseRef() {
        assertThat(TypeScriptTypeRef.parse("keyof T")).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("T");
    }

    @Test
    public void readonly_yieldsBaseRef() {
        assertThat(TypeScriptTypeRef.parse("readonly T")).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("T");
    }

    @Test
    public void stackedModifiers_yieldsBaseRef() {
        assertThat(TypeScriptTypeRef.parse("readonly keyof T")).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("T");
    }

    // ------------------------------------------------------------------
    // Primitives (case-sensitive)
    // ------------------------------------------------------------------

    @Test
    public void primitives_areDropped() {
        for (String primitive : List.of(
                "string", "number", "boolean", "any", "unknown", "void", "never",
                "null", "undefined", "object", "symbol", "bigint", "this", "true", "false")) {
            assertThat(TypeScriptTypeRef.parse(primitive)).as(primitive).isEmpty();
        }
    }

    @Test
    public void primitiveCaseIsSensitive_StringIsNotADroppedPrimitive() {
        assertThat(TypeScriptTypeRef.parse("String")).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("String");
    }

    @Test
    public void primitiveInUnion_isDroppedButOtherPartsStay() {
        assertThat(TypeScriptTypeRef.parse("string | null | Foo"))
                .extracting(TypeScriptTypeRef::baseName).containsExactly("Foo");
    }

    // ------------------------------------------------------------------
    // Dropped shapes
    // ------------------------------------------------------------------

    @Test
    public void functionTypes_areDropped() {
        assertThat(TypeScriptTypeRef.parse("(x: number) => void")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("() => Foo")).isEmpty();
    }

    @Test
    public void functionTypeInsideGeneric_isKeptAsBaseButArgDropped() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Foo<() => Bar>");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
        assertThat(refs.get(0).genericArgs()).isEmpty();
    }

    @Test
    public void objectTypes_areDropped() {
        assertThat(TypeScriptTypeRef.parse("{ a: string }")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("{ a: string; b: number }")).isEmpty();
    }

    @Test
    public void tuples_areDropped() {
        assertThat(TypeScriptTypeRef.parse("[string, number]")).isEmpty();
    }

    @Test
    public void literalTypes_areDropped() {
        assertThat(TypeScriptTypeRef.parse("'x'")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("\"x\"")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("`x`")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("42")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("-1.5")).isEmpty();
    }

    @Test
    public void typeofAndInfer_areDropped() {
        assertThat(TypeScriptTypeRef.parse("typeof X")).isEmpty();
        assertThat(TypeScriptTypeRef.parse("infer X")).isEmpty();
    }

    // ------------------------------------------------------------------
    // Qualifiers
    // ------------------------------------------------------------------

    @Test
    public void qualifiedName_yieldsQualifierAndBaseName() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("ns.Foo");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).qualifier()).isEqualTo("ns");
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
        assertThat(refs.get(0).rawText()).isEqualTo("ns.Foo");
    }

    @Test
    public void unqualifiedName_hasNullQualifier() {
        assertThat(TypeScriptTypeRef.parse("Foo")).extracting(TypeScriptTypeRef::qualifier)
                .containsExactly((String) null);
    }

    // ------------------------------------------------------------------
    // Generic depth
    // ------------------------------------------------------------------

    @Test
    public void genericsAreParsedThreeLevelsDeep() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("A<B<C<D<E>>>>");

        assertThat(refs).hasSize(1);
        TypeScriptTypeRef a = refs.get(0);
        assertThat(a.baseName()).isEqualTo("A");
        assertThat(a.genericArgs()).hasSize(1);

        TypeScriptTypeRef b = a.genericArgs().get(0);
        assertThat(b.baseName()).isEqualTo("B");
        assertThat(b.genericArgs()).hasSize(1);

        TypeScriptTypeRef c = b.genericArgs().get(0);
        assertThat(c.baseName()).isEqualTo("C");
        assertThat(c.genericArgs()).hasSize(1);

        TypeScriptTypeRef d = c.genericArgs().get(0);
        assertThat(d.baseName()).isEqualTo("D");
        assertThat(d.genericArgs()).isEmpty();   // depth limit: E is not parsed
    }

    @Test
    public void multipleGenericArgs_areSplitOnTopLevelCommas() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Map<string, Foo>");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Map");
        assertThat(refs.get(0).genericArgs()).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("Foo");   // string is a primitive, dropped
    }

    // ------------------------------------------------------------------
    // parseBase
    // ------------------------------------------------------------------

    @Test
    public void parseBase_stripsGenericArgs() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parseBase("Promise<Foo[]>");

        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Promise");
        assertThat(refs.get(0).genericArgs()).isEmpty();
    }

    @Test
    public void parseBase_keepsUnionParts() {
        assertThat(TypeScriptTypeRef.parseBase("A | B")).extracting(TypeScriptTypeRef::baseName)
                .containsExactly("A", "B");
    }
}
