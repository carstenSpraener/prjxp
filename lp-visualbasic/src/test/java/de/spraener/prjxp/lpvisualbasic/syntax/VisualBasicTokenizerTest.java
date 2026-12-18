package de.spraener.prjxp.lpvisualbasic.syntax;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class VisualBasicTokenizerTest {

    // --- maskCode ---

    @Test
    public void keepsPlainCodeUnchanged() {
        assertThat(VisualBasicTokenizer.maskCode("x = 1")).isEqualTo("x = 1");
    }

    @Test
    public void masksSingleQuoteCommentsKeepingTheMarkerAndOffsets() {
        assertThat(VisualBasicTokenizer.maskCode("x = 1 ' note"))
                .isEqualTo("x = 1 '     ")
                .hasSameSizeAs("x = 1 ' note");
    }

    @Test
    public void masksStringContentsKeepingTheQuotes() {
        assertThat(VisualBasicTokenizer.maskCode("s = \"Hello\""))
                .isEqualTo("s = \"     \"")
                .hasSameSizeAs("s = \"Hello\"");
    }

    @Test
    public void treatsDoubleQuoteInsideStringAsEscapedQuote() {
        assertThat(VisualBasicTokenizer.maskCode("s = \"a\"\"b\""))
                .isEqualTo("s = \" \"\" \"")
                .hasSameSizeAs("s = \"a\"\"b\"");
    }

    @Test
    public void doesNotStartACommentForAQuoteInsideAString() {
        assertThat(VisualBasicTokenizer.maskCode("s = \"it's fine\""))
                .isEqualTo("s = \"         \"");
    }

    @Test
    public void masksRemCommentAtStartOfTrimmedLine() {
        assertThat(VisualBasicTokenizer.maskCode("Rem does things"))
                .isEqualTo("Rem            ")
                .hasSameSizeAs("Rem does things");
    }

    @Test
    public void masksIndentedRemCommentKeepingLeadingWhitespace() {
        assertThat(VisualBasicTokenizer.maskCode("    Rem indented"))
                .isEqualTo("    Rem         ");
    }

    @Test
    public void doesNotTreatRemPrefixOfAWordAsComment() {
        assertThat(VisualBasicTokenizer.maskCode("Remark = 5")).isEqualTo("Remark = 5");
    }

    @Test
    public void masksTrailingCommentAfterContinuationUnderscore() {
        assertThat(VisualBasicTokenizer.maskCode("x = 1 _ ' cont"))
                .isEqualTo("x = 1 _ '     ");
    }

    // --- logicalLines ---

    @Test
    public void returnsLinesUnchangedWithoutContinuation() {
        assertThat(VisualBasicTokenizer.logicalLines(List.of("a", "b")))
                .containsExactly("a", "b");
    }

    @Test
    public void joinsTrailingUnderscoreWithNextLine() {
        assertThat(VisualBasicTokenizer.logicalLines(List.of("x = 1 _", "    2")))
                .containsExactly("x = 1 2", "");
    }

    @Test
    public void joinsTrailingUnderscoreFollowedByComment() {
        assertThat(VisualBasicTokenizer.logicalLines(List.of("x = 1 _ ' c", "2")))
                .containsExactly("x = 1 2", "");
    }

    @Test
    public void joinsChainedContinuations() {
        assertThat(VisualBasicTokenizer.logicalLines(List.of("a _", "b _", "c")))
                .containsExactly("a b c", "", "");
    }

    @Test
    public void doesNotContinueOnUnderscoreInsideString() {
        assertThat(VisualBasicTokenizer.logicalLines(List.of("s = \"_\"", "x")))
                .containsExactly("s = \" \"", "x");
    }

    // --- statements ---

    @Test
    public void splitsAtColons() {
        assertThat(VisualBasicTokenizer.statements("a = 1 : b = 2"))
                .containsExactly("a = 1", "b = 2");
    }

    @Test
    public void doesNotSplitAtColonInsideString() {
        assertThat(VisualBasicTokenizer.statements("a = \"x : y\""))
                .containsExactly("a = \"     \"");
    }

    @Test
    public void doesNotSplitAtColonInsideComment() {
        assertThat(VisualBasicTokenizer.statements("x = 1 ' note : more"))
                .containsExactly("x = 1 '");
    }

    @Test
    public void dropsEmptyStatements() {
        assertThat(VisualBasicTokenizer.statements("a : : b"))
                .containsExactly("a", "b");
    }

    @Test
    public void returnsSingleStatementWithoutColon() {
        assertThat(VisualBasicTokenizer.statements("a = 1"))
                .containsExactly("a = 1");
    }
}
