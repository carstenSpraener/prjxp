package de.spraener.prjxp.lppl1.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PliSourceReaderTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/pli/" + name);
    }

    @Test
    void blockCommentSpanningThreeLines_doesNotShiftLineNumbers() throws IOException {
        PliSource source = new PliSourceReader().read(fixture("Comments.pli"));

        // the /* … */ block occupies physical lines 1-3 (0-based 0-2) and is removed
        // without shifting: the *PROCESS directive that follows is still on line index 3
        List<PliStatement> statements = source.statements();
        PliStatement process = statements.stream()
                .filter(s -> s.text().startsWith("*PROCESS")).findFirst().orElse(null);
        assertThat(process).as("*PROCESS directive").isNotNull();
        assertThat(process.fromLine()).isEqualTo(3);
        assertThat(process.toLine()).isEqualTo(3);

        // the procedure that follows the directive is on line index 4, not shifted
        PliStatement proc = statements.stream()
                .filter(s -> s.text().startsWith("COMMENTS:")).findFirst().orElse(null);
        assertThat(proc).isNotNull();
        assertThat(proc.fromLine()).isEqualTo(4);
    }

    @Test
    void processDirectiveIsAStatement_columnOneStarIsNot() throws IOException {
        PliSource source = new PliSourceReader().read(fixture("Comments.pli"));
        List<PliStatement> statements = source.statements();

        // *PROCESS is a statement
        assertThat(statements).anySatisfy(s ->
                assertThat(s.text()).isEqualTo("*PROCESS LISTING"));
        // the column-1 '*' comment line ("* a column-1 comment line") is NOT a statement
        assertThat(statements).noneSatisfy(s ->
                assertThat(s.text()).contains("a column-1 comment line"));
    }

    @Test
    void statementSplitOverFourPhysicalLines_hasOneFromToPair(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Split.pli").toFile();
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "DCL X = 1 +\n" +
                "     2 +\n" +
                "     3 +\n" +
                "     4;\n" +
                "END P;\n",
                StandardCharsets.UTF_8);

        PliSource source = new PliSourceReader().read(f);
        List<PliStatement> statements = source.statements();

        PliStatement dcl = statements.stream()
                .filter(s -> s.text().startsWith("DCL X")).findFirst().orElse(null);
        assertThat(dcl).as("the DCL statement").isNotNull();
        // spans physical lines 1-4 (0-based 1..4): one fromLine/toLine pair
        assertThat(dcl.fromLine()).isEqualTo(1);
        assertThat(dcl.toLine()).isEqualTo(4);
        // internal whitespace collapsed to single spaces
        assertThat(dcl.text()).isEqualTo("DCL X = 1 + 2 + 3 + 4;");
    }

    @Test
    void execSqlIncludeIsOneStatement(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Inc.pli").toFile();
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "EXEC SQL INCLUDE MEMBER;\n" +
                "END P;\n",
                StandardCharsets.UTF_8);

        PliSource source = new PliSourceReader().read(f);
        List<PliStatement> statements = source.statements();

        PliStatement inc = statements.stream()
                .filter(s -> s.text().toUpperCase().contains("INCLUDE")).findFirst().orElse(null);
        assertThat(inc).isNotNull();
        assertThat(inc.text()).isEqualTo("EXEC SQL INCLUDE MEMBER;");
        assertThat(inc.fromLine()).isEqualTo(1);
        assertThat(inc.toLine()).isEqualTo(1);
    }

    @Test
    void doubledQuoteInsideString_isAnEscape(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Quote.pli").toFile();
        // the ';' inside the string (after the doubled-quote escape) must not terminate the statement
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "DCL S CHAR(20) INITIAL('it''s; here');\n" +
                "END P;\n",
                StandardCharsets.UTF_8);

        PliSource source = new PliSourceReader().read(f);
        List<PliStatement> statements = source.statements();

        PliStatement dcl = statements.stream()
                .filter(s -> s.text().startsWith("DCL S")).findFirst().orElse(null);
        assertThat(dcl).isNotNull();
        // the statement runs to the real ';' on the same line, not the one inside the string
        assertThat(dcl.toLine()).isEqualTo(1);
        assertThat(dcl.text()).contains("it''s; here");
    }

    @Test
    void trailingUnterminatedStatement_becomesAStatement(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Trail.pli").toFile();
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "DCL X = 1\n",
                StandardCharsets.UTF_8);

        PliSource source = new PliSourceReader().read(f);
        List<PliStatement> statements = source.statements();

        PliStatement dcl = statements.stream()
                .filter(s -> s.text().startsWith("DCL X")).findFirst().orElse(null);
        assertThat(dcl).isNotNull();
        assertThat(dcl.fromLine()).isEqualTo(1);
        assertThat(dcl.toLine()).isEqualTo(1); // last contributing line
    }

    @Test
    void fileWithNoStatements_yieldsEmptyList(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Empty.pli").toFile();
        Files.writeString(f.toPath(),
                "/* only a comment */\n" +
                "* another comment\n",
                StandardCharsets.UTF_8);

        PliSource source = new PliSourceReader().read(f);
        assertThat(source.statements()).isNotNull().isEmpty();
    }

    @Test
    void percentDirectiveLine_isAStatementOnItsOwn(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("Pct.pli").toFile();
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "%DCL X FIXED;\n" +
                "END P;\n",
                StandardCharsets.UTF_8);

        PliSource source = new PliSourceReader().read(f);
        List<PliStatement> statements = source.statements();

        PliStatement dcl = statements.stream()
                .filter(s -> s.text().startsWith("%DCL")).findFirst().orElse(null);
        assertThat(dcl).isNotNull();
        assertThat(dcl.fromLine()).isEqualTo(1);
        assertThat(dcl.toLine()).isEqualTo(1);
    }
}
