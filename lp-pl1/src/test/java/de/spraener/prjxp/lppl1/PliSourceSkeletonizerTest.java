package de.spraener.prjxp.lppl1;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class PliSourceSkeletonizerTest {

    private final PliSourceSkeletonizer uut = new PliSourceSkeletonizer();

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/pli/" + name);
    }

    // ------------------------------------------------------------------
    // supports()
    // ------------------------------------------------------------------

    @Test
    void supports_pliAndPl1_caseInsensitive() {
        assertThat(uut.supports(new File("Foo.pli"), "pli")).isTrue();
        assertThat(uut.supports(new File("Foo.pl1"), "pl1")).isTrue();
        assertThat(uut.supports(new File("Foo.PLI"), "PLI")).isTrue(); // upper case
        assertThat(uut.supports(new File("Foo.pli"), ".pli")).isTrue(); // leading dot
    }

    @Test
    void doesNotSupportOtherEndings() {
        assertThat(uut.supports(new File("Foo.cbl"), "cbl")).isFalse();
        assertThat(uut.supports(new File("Foo.java"), "java")).isFalse();
        // ending that does not match the file name
        assertThat(uut.supports(new File("Foo.pli"), "java")).isFalse();
    }

    // ------------------------------------------------------------------
    // Main.pli skeleton
    // ------------------------------------------------------------------

    @Test
    void mainPl1_emitsProceduresSignaturesAndDcl1() throws Exception {
        String skeleton = uut.skeletonize(fixture("Main.pli"));

        assertThat(skeleton).contains("* procedure MAIN\n");
        assertThat(skeleton).contains("MAIN: PROCEDURE OPTIONS(MAIN);\n");
        assertThat(skeleton).contains("* procedure MAIN.NESTED\n");
        assertThat(skeleton).contains("NESTED: PROCEDURE (R);\n");
        assertThat(skeleton).contains("* declarations\n");
        // the level-1 declaration group, collapsed to one line
        assertThat(skeleton).contains("DCL 1 STMT_REC, ACCT CHAR(8), AMT FIXED(7,2);");
    }

    @Test
    void mainPl1_omitsExecutableStatementsAndDirectives() throws Exception {
        String skeleton = uut.skeletonize(fixture("Main.pli"));

        assertThat(skeleton).doesNotContain("CALL NESTED");
        assertThat(skeleton).doesNotContain("READ FILE");
        assertThat(skeleton).doesNotContain("PUT LIST");
        assertThat(skeleton).doesNotContain("%INCLUDE");
        assertThat(skeleton).doesNotContain("*PROCESS");
        // a DCL without a level is not a level-1 declaration
        assertThat(skeleton).doesNotContain("DCL INPUT FILE");
        assertThat(skeleton).doesNotContain("DCL R REF");
    }

    @Test
    void commentsPl1_emitsProcedureWithoutDeclarations() throws Exception {
        String skeleton = uut.skeletonize(fixture("Comments.pli"));

        assertThat(skeleton).contains("* procedure COMMENTS\n");
        assertThat(skeleton).contains("COMMENTS: PROCEDURE;\n");
        assertThat(skeleton).doesNotContain("* declarations");
        assertThat(skeleton).doesNotContain("EXEC SQL");
    }

    // ------------------------------------------------------------------
    // Failure / edge cases
    // ------------------------------------------------------------------

    @Test
    void scanFailure_returnsEmptyString() throws Exception {
        assertThat(uut.skeletonize(new File("does/not/exist.pli"))).isEmpty();
    }

    @Test
    void fileWithoutProcedures_noProcedureLines(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("NoProc.pli").toFile();
        Files.writeString(f.toPath(), "DCL X FIXED;\nX = 1;\n", StandardCharsets.UTF_8);

        String skeleton = uut.skeletonize(f);

        assertThat(skeleton).doesNotContain("* procedure");
        assertThat(skeleton).doesNotContain("DCL X");
    }
}
