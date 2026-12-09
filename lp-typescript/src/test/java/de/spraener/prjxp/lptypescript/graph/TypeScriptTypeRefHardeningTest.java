package de.spraener.prjxp.lptypescript.graph;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 06 hardening tests for {@link TypeScriptTypeRef}: {@code any} and {@code unknown}
 * must not produce refs (and therefore no edges). Single-letter type parameters are NOT
 * dropped at the ref level — the {@link TypeScriptTypeResolver} handles that by checking
 * whether the name is a declared in-project type (see {@link TypeScriptGraphHardeningTest}).
 */
public class TypeScriptTypeRefHardeningTest {

    // ------------------------------------------------------------------
    // any / unknown
    // ------------------------------------------------------------------

    @Test
    public void any_dropped() {
        assertThat(TypeScriptTypeRef.parse("any")).isEmpty();
    }

    @Test
    public void unknown_dropped() {
        assertThat(TypeScriptTypeRef.parse("unknown")).isEmpty();
    }

    @Test
    public void anyInUnion_dropped() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Foo | any");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
    }

    @Test
    public void unknownInUnion_dropped() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Foo | unknown");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
    }

    // ------------------------------------------------------------------
    // parseBase (for FIELD/PARAM/RETURN edges)
    // ------------------------------------------------------------------

    @Test
    public void parseBase_any_dropped() {
        assertThat(TypeScriptTypeRef.parseBase("any")).isEmpty();
    }

    @Test
    public void parseBase_unknown_dropped() {
        assertThat(TypeScriptTypeRef.parseBase("unknown")).isEmpty();
    }

    @Test
    public void parseBase_realType_preserved() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parseBase("Foo");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
    }

    @Test
    public void parseBase_arrayOfRealType() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parseBase("Foo[]");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
    }

    @Test
    public void parseBase_genericWithRealArg() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parseBase("Promise<Foo>");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("Promise");
    }

    @Test
    public void parseBase_qualifiedName() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parseBase("ns.Foo");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).qualifier()).isEqualTo("ns");
        assertThat(refs.get(0).baseName()).isEqualTo("Foo");
    }

    // ------------------------------------------------------------------
    // Single-letter names: NOT dropped at the ref level (the resolver
    // checks whether the name is a declared in-project type).
    // ------------------------------------------------------------------

    @Test
    public void singleLetterName_preservedAtRefLevel() {
        // A single uppercase letter is preserved; the resolver decides whether
        // it resolves to a declared type.
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("T");
        assertThat(refs).hasSize(1);
        assertThat(refs.get(0).baseName()).isEqualTo("T");
    }

    @Test
    public void singleLetterInUnion_preservedAtRefLevel() {
        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse("Foo | T");
        assertThat(refs).hasSize(2);
    }
}
