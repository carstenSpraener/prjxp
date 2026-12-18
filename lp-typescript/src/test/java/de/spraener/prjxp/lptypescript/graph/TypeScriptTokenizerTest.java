package de.spraener.prjxp.lptypescript.graph;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptTokenizer}: comment/string/template masking with preserved
 * line count and line lengths.
 */
public class TypeScriptTokenizerTest {

    // ------------------------------------------------------------------
    // Line comments
    // ------------------------------------------------------------------

    @Test
    public void lineComment_maskedToLineEnd() {
        // "foo(); // bar()" is 15 chars; "//" starts at index 7
        List<String> masked = TypeScriptTokenizer.mask(List.of("foo(); // bar()"));

        assertThat(masked).containsExactly("foo();         ");
    }

    @Test
    public void lineCommentInsideExpression_onlyCommentMasked() {
        // "a = b; // c(d)" is 14 chars; "//" starts at index 7
        List<String> masked = TypeScriptTokenizer.mask(List.of("a = b; // c(d)"));

        assertThat(masked).containsExactly("a = b;        ");
    }

    // ------------------------------------------------------------------
    // Block comments
    // ------------------------------------------------------------------

    @Test
    public void blockCommentSingleLine_masked() {
        // "a /* x */ b" is 11 chars; "/* x */" is 7 chars
        List<String> masked = TypeScriptTokenizer.mask(List.of("a /* x */ b"));

        assertThat(masked).containsExactly("a         b");
    }

    @Test
    public void blockCommentAcrossLines_stateCarriesOver() {
        List<String> masked = TypeScriptTokenizer.mask(List.of(
                "a /* start",
                "mid",
                "end */ b"));

        assertThat(masked).containsExactly(
                "a         ",
                "   ",
                "       b");
    }

    @Test
    public void blockCommentHidesCalls() {
        List<String> masked = TypeScriptTokenizer.mask(List.of(
                "/* foo()",
                "   bar() */ baz()"));

        assertThat(masked).containsExactly(
                "        ",
                "            baz()");
    }

    // ------------------------------------------------------------------
    // String literals
    // ------------------------------------------------------------------

    @Test
    public void doubleQuotedString_masked() {
        // "x = \"a(b)\";" is 11 chars; the quoted part is 6 chars
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = \"a(b)\";"));

        assertThat(masked).containsExactly("x =       ;");
    }

    @Test
    public void singleQuotedString_masked() {
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = 'a(b)';"));

        assertThat(masked).containsExactly("x =       ;");
    }

    @Test
    public void escapedQuote_doesNotEndTheString() {
        // "x = \"a\\\"b(c)\";" is 14 chars; the quoted part is 9 chars
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = \"a\\\"b(c)\";"));

        assertThat(masked).containsExactly("x =          ;");
    }

    @Test
    public void stringFollowedByCode_codeStays() {
        List<String> masked = TypeScriptTokenizer.mask(List.of("log(\"hi\"); foo()"));

        assertThat(masked).containsExactly("log(    ); foo()");
    }

    // ------------------------------------------------------------------
    // Template literals
    // ------------------------------------------------------------------

    @Test
    public void templateLiteral_completelyMasked() {
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = `a(b)`;"));

        assertThat(masked).containsExactly("x =       ;");
    }

    @Test
    public void templateInterpolation_completelyMasked() {
        // "x = `a${foo()}b`;" is 17 chars; the template is 12 chars
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = `a${foo()}b`;"));

        assertThat(masked).containsExactly("x =             ;");
    }

    @Test
    public void templateLiteralAcrossLines_stateCarriesOver() {
        List<String> masked = TypeScriptTokenizer.mask(List.of(
                "x = `a",
                "b${c()}",
                "d`; e()"));

        assertThat(masked).containsExactly(
                "x =   ",
                "       ",
                "  ; e()");
    }

    @Test
    public void escapedBacktick_doesNotEndTheTemplate() {
        // "x = `a\\`b`; c()" is 14 chars; the template is 6 chars
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = `a\\`b`; c()"));

        assertThat(masked).containsExactly("x =       ; c()");
    }

    // ------------------------------------------------------------------
    // Regex literals (documented limitation: not masked)
    // ------------------------------------------------------------------

    @Test
    public void regexLiteral_leftUnchanged() {
        List<String> masked = TypeScriptTokenizer.mask(List.of("x = /a(b)/;"));

        assertThat(masked).containsExactly("x = /a(b)/;");
    }

    // ------------------------------------------------------------------
    // Invariants
    // ------------------------------------------------------------------

    @Test
    public void mask_preservesLineCountAndLengths() {
        List<String> lines = List.of(
                "a /* x",
                "y = 'z'; // w",
                "`t${u()}`",
                "v()");
        List<String> masked = TypeScriptTokenizer.mask(lines);

        assertThat(masked).hasSameSizeAs(lines);
        for (int i = 0; i < lines.size(); i++) {
            assertThat(masked.get(i)).as("line %d length", i).hasSameSizeAs(lines.get(i));
        }
    }

    @Test
    public void maskLine_stateIsMutableAcrossCalls() {
        TypeScriptTokenizer.MaskState state = new TypeScriptTokenizer.MaskState();

        String first = TypeScriptTokenizer.maskLine("a /* open", state);
        String second = TypeScriptTokenizer.maskLine("still comment", state);
        String third = TypeScriptTokenizer.maskLine("close */ b", state);
        String fourth = TypeScriptTokenizer.maskLine("c()", state);

        assertThat(first).isEqualTo("a        ");
        assertThat(second).isEqualTo("             ");
        assertThat(third).isEqualTo("         b");
        assertThat(fourth).isEqualTo("c()");
    }

    @Test
    public void mask_emptyInput_emptyOutput() {
        assertThat(TypeScriptTokenizer.mask(List.of())).isEmpty();
    }
}
