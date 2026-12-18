package de.spraener.prjxp.lptypescript.graph;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptCallSite#extract}: call-site extraction from masked body lines
 * (unqualified, qualified, {@code this}/{@code super}, constructor calls, chains, keywords,
 * declaration lines).
 */
public class TypeScriptCallSiteTest {

    // ------------------------------------------------------------------
    // Basic extraction
    // ------------------------------------------------------------------

    @Test
    public void unqualifiedCall_receiverNull() {
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    foo();"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite(null, "foo", 0, false));
    }

    @Test
    public void qualifiedCall_receivesReceiver() {
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    calc.add(1, 2);"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite("calc", "add", 0, false));
    }

    @Test
    public void thisCall_receivesThis() {
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    this.check();"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite("this", "check", 0, false));
    }

    @Test
    public void superCall_receivesSuper() {
        // the string is already masked by the tokenizer
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    super.log(      );"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite("super", "log", 0, false));
    }

    @Test
    public void constructorCall_flagged() {
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("    const c = new Calculator();"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite(null, "Calculator", 0, true));
    }

    @Test
    public void multipleCallsOnOneLine_allExtracted() {
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    a(); b();"), 0);

        assertThat(sites).containsExactly(
                new TypeScriptCallSite(null, "a", 0, false),
                new TypeScriptCallSite(null, "b", 0, false));
    }

    @Test
    public void nestedCall_innerCallAlsoExtracted() {
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    foo(bar());"), 0);

        assertThat(sites).containsExactly(
                new TypeScriptCallSite(null, "foo", 0, false),
                new TypeScriptCallSite(null, "bar", 0, false));
    }

    // ------------------------------------------------------------------
    // Chains
    // ------------------------------------------------------------------

    @Test
    public void chainContinuation_discarded() {
        // a.b().c() yields only a.b; the .c continuation is discarded
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("    a.b().c();"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite("a", "b", 0, false));
    }

    @Test
    public void thisFieldCall_keptWithFieldReceiver() {
        // this.calc.add() yields receiver "calc" (stage 3), not a discarded chain
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("    this.calc.add(1, 2);"), 0);

        assertThat(sites).containsExactly(new TypeScriptCallSite("calc", "add", 0, false));
    }

    // ------------------------------------------------------------------
    // Keywords and declaration lines
    // ------------------------------------------------------------------

    @Test
    public void keywordCallName_discarded() {
        List<TypeScriptCallSite> sites = TypeScriptCallSite.extract(List.of("x = y; if (z) {"), 0);

        assertThat(sites).isEmpty();
    }

    @Test
    public void methodDeclarationLine_skipped() {
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("  add(a: number, b: number): number {"), 0);

        assertThat(sites).isEmpty();
    }

    @Test
    public void functionDeclarationLine_skipped() {
        // the Phase-01 function pattern matches a line ending in ")" (the "{" is on the next line)
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("export function greet(name: string)"), 0);

        assertThat(sites).isEmpty();
    }

    @Test
    public void controlFlowBlock_skipped() {
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("    if (x) {"), 0);

        assertThat(sites).isEmpty();
    }

    @Test
    public void emptyLine_noSites() {
        assertThat(TypeScriptCallSite.extract(List.of("    "), 0)).isEmpty();
    }

    @Test
    public void maskedStringLine_noSites() {
        // the string content is masked by the tokenizer; only the skeleton remains
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("    const s =           ;"), 0);

        assertThat(sites).isEmpty();
    }

    // ------------------------------------------------------------------
    // Line numbers
    // ------------------------------------------------------------------

    @Test
    public void lineNumbers_offsetByFirstLine() {
        List<TypeScriptCallSite> sites =
                TypeScriptCallSite.extract(List.of("    a();", "    b();"), 10);

        assertThat(sites).containsExactly(
                new TypeScriptCallSite(null, "a", 10, false),
                new TypeScriptCallSite(null, "b", 11, false));
    }

    @Test
    public void emptyInput_emptyOutput() {
        assertThat(TypeScriptCallSite.extract(List.of(), 0)).isEmpty();
    }

    // ------------------------------------------------------------------
    // isKeyword
    // ------------------------------------------------------------------

    @Test
    public void isKeyword_controlFlowAndLiterals() {
        assertThat(TypeScriptCallSite.isKeyword("if")).isTrue();
        assertThat(TypeScriptCallSite.isKeyword("while")).isTrue();
        assertThat(TypeScriptCallSite.isKeyword("this")).isTrue();
        assertThat(TypeScriptCallSite.isKeyword("super")).isTrue();
        assertThat(TypeScriptCallSite.isKeyword("new")).isTrue();
        assertThat(TypeScriptCallSite.isKeyword("require")).isTrue();
    }

    @Test
    public void isKeyword_caseSensitiveAndOrdinaryNames() {
        assertThat(TypeScriptCallSite.isKeyword("If")).isFalse();
        assertThat(TypeScriptCallSite.isKeyword("foo")).isFalse();
        assertThat(TypeScriptCallSite.isKeyword(null)).isFalse();
    }
}
