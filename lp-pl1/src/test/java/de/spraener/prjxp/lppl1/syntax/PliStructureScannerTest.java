package de.spraener.prjxp.lppl1.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PliStructureScannerTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/pli/" + name);
    }

    @Test
    void mainPl1_oneTopLevelOneNestedTwoLabels() {
        PliFileModel model = new PliStructureScanner().scan(fixture("Main.pli"));

        assertThat(model.procedures()).hasSize(1);
        PliProcedure main = model.procedures().get(0);
        assertThat(main.name()).isEqualTo("MAIN");
        assertThat(main.qualifiedName()).isEqualTo("MAIN");
        assertThat(main.parent()).isNull();

        // one nested procedure
        assertThat(main.procedures()).hasSize(1);
        PliProcedure nested = main.procedures().get(0);
        assertThat(nested.name()).isEqualTo("NESTED");
        assertThat(nested.qualifiedName()).isEqualTo("MAIN.NESTED");
        assertThat(nested.parent()).isEqualTo("MAIN");

        // two labels
        assertThat(main.labels()).extracting(PliLabel::name)
                .containsExactly("READ_LOOP", "WRITE_OUT");
    }

    @Test
    void mainPl1_rangesTileTheFile() {
        PliFileModel model = new PliStructureScanner().scan(fixture("Main.pli"));
        String[] lines = model.rawLines();
        int lastLine = lines.length - 1;

        PliProcedure main = model.procedures().get(0);
        PliProcedure nested = main.procedures().get(0);

        // header is the lines above the first procedure
        assertThat(main.fromLine()).isEqualTo(4);
        // the top-level procedure tiles to EOF
        assertThat(main.toLine()).isEqualTo(lastLine);
        // the nested procedure ends at its own END line
        assertThat(nested.fromLine()).isEqualTo(14);
        assertThat(nested.toLine()).isEqualTo(17);

        // the nested range is strictly inside the top-level range
        assertThat(nested.fromLine()).isGreaterThan(main.fromLine());
        assertThat(nested.toLine()).isLessThanOrEqualTo(main.toLine());

        // labels are inside the top-level range and outside the nested range
        for (PliLabel label : main.labels()) {
            assertThat(label.fromLine()).isBetween(main.fromLine(), main.toLine());
            assertThat(label.toLine()).isLessThan(nested.fromLine());
        }
    }

    @Test
    void mainPl1_includeCollected() {
        PliFileModel model = new PliStructureScanner().scan(fixture("Main.pli"));
        assertThat(model.includes()).extracting(PliInclude::member)
                .containsExactly("MAINDCL");
    }

    @Test
    void commentsPl1_execSqlIncludeCollected() {
        PliFileModel model = new PliStructureScanner().scan(fixture("Comments.pli"));
        assertThat(model.procedures()).hasSize(1);
        assertThat(model.procedures().get(0).name()).isEqualTo("COMMENTS");
        assertThat(model.includes()).extracting(PliInclude::member)
                .containsExactly("SQLDCL");
    }

    @Test
    void procShortForm_isAccepted(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("Short.pl1").toFile();
        Files.writeString(f.toPath(),
                "A: PROC;\n" +
                "B: PROC;\n" +
                "END B;\n" +
                "END A;\n",
                StandardCharsets.UTF_8);

        PliFileModel model = new PliStructureScanner().scan(f);
        assertThat(model.procedures()).hasSize(1);
        PliProcedure a = model.procedures().get(0);
        assertThat(a.name()).isEqualTo("A");
        assertThat(a.procedures()).extracting(PliProcedure::name).containsExactly("B");
        assertThat(a.procedures().get(0).qualifiedName()).isEqualTo("A.B");
    }

    @Test
    void missingEnd_extendsToLastStatementLine(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("Open.pli").toFile();
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "DCL X FIXED;\n" +
                "X = 1;\n",
                StandardCharsets.UTF_8);

        PliFileModel model = new PliStructureScanner().scan(f);
        assertThat(model.procedures()).hasSize(1);
        // no END P; → the procedure extends to the last statement line
        assertThat(model.procedures().get(0).toLine()).isEqualTo(2);
    }

    @Test
    void twoTopLevelProcedures_tileTheFile(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("Two.pli").toFile();
        Files.writeString(f.toPath(),
                "FIRST: PROCEDURE;\n" +
                "DCL A FIXED;\n" +
                "END FIRST;\n" +
                "\n" +
                "SECOND: PROCEDURE;\n" +
                "DCL B FIXED;\n" +
                "END SECOND;\n",
                StandardCharsets.UTF_8);

        PliFileModel model = new PliStructureScanner().scan(f);
        assertThat(model.procedures()).extracting(PliProcedure::name)
                .containsExactly("FIRST", "SECOND");
        // FIRST ends before SECOND starts; SECOND ends at EOF
        assertThat(model.procedures().get(0).toLine()).isEqualTo(3); // line before SECOND (index 4)
        assertThat(model.procedures().get(1).fromLine()).isEqualTo(4);
        assertThat(model.procedures().get(1).toLine()).isEqualTo(6); // last line
    }

    @Test
    void reservedNames_areNotLabels(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("Resv.pli").toFile();
        Files.writeString(f.toPath(),
                "P: PROCEDURE;\n" +
                "IF: DCL X;\n" +
                "ELSE: DCL Y;\n" +
                "DO: DCL Z;\n" +
                "END P;\n",
                StandardCharsets.UTF_8);

        PliFileModel model = new PliStructureScanner().scan(f);
        assertThat(model.procedures().get(0).labels()).isEmpty();
    }
}
