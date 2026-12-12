package de.spraener.prjxp.lpcobol;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CobolSourceSkeletonizerTest {

    private final CobolSourceSkeletonizer skeletonizer = new CobolSourceSkeletonizer();

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/cobol/" + name);
    }

    // ------------------------------------------------------------------
    // supports()
    // ------------------------------------------------------------------

    @Test
    void supportsCblCobCpy_caseInsensitive() {
        assertThat(skeletonizer.supports(new File("Foo.cbl"), "cbl")).isTrue();
        assertThat(skeletonizer.supports(new File("Foo.cob"), "cob")).isTrue();
        assertThat(skeletonizer.supports(new File("Foo.cpy"), "cpy")).isTrue();
        assertThat(skeletonizer.supports(new File("Foo.CBL"), "CBL")).isTrue(); // upper case
        assertThat(skeletonizer.supports(new File("Foo.cbl"), ".cbl")).isTrue(); // leading dot
    }

    @Test
    void doesNotSupportBmsOrOther() {
        assertThat(skeletonizer.supports(new File("Foo.bms"), "bms")).isFalse();
        assertThat(skeletonizer.supports(new File("Foo.java"), "java")).isFalse();
        // ending that does not match the file name
        assertThat(skeletonizer.supports(new File("Foo.cbl"), "java")).isFalse();
    }

    // ------------------------------------------------------------------
    // Program skeleton
    // ------------------------------------------------------------------

    @Test
    void program_emitsProgramRecordsAndParagraphs() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("FixedProgram.cbl"));

        assertThat(skeleton).contains("* program TACARA");
        assertThat(skeleton).contains("PROGRAM-ID. TACARA.");
        assertThat(skeleton).contains("TAC-RECORD");
        assertThat(skeleton).contains("TAC-REDEF");
        assertThat(skeleton).contains("MAIN.");
        assertThat(skeleton).contains("SETUP-1.");
        assertThat(skeleton).contains("SETUP-2.");
    }

    @Test
    void program_omitsStatementAndFieldLines() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("FixedProgram.cbl"));

        assertThat(skeleton).doesNotContain("MOVE");
        assertThat(skeleton).doesNotContain("EXEC CICS");
        assertThat(skeleton).doesNotContain("XCTL");
        assertThat(skeleton).doesNotContain("PERFORM");
        assertThat(skeleton).doesNotContain("CALL");
        // 05-level field internals are omitted (only the 01 record header is kept)
        assertThat(skeleton).doesNotContain("TAC-KEY");
        assertThat(skeleton).doesNotContain("WS-PGM");
    }

    // ------------------------------------------------------------------
    // Copybook skeleton
    // ------------------------------------------------------------------

    @Test
    void copybook_emitsCopybookNameAndRecords_noProgramLine() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("FixedCopybook.cpy"));

        assertThat(skeleton).contains("* copybook FIXEDCOPYBOOK");
        assertThat(skeleton).contains("TAC-RECORD");
        assertThat(skeleton).contains("TAC-OTHER");
        assertThat(skeleton).doesNotContain("PROGRAM-ID.");
        assertThat(skeleton).doesNotContain("* paragraphs");
        // the 77 constant is not a 01 record
        assertThat(skeleton).doesNotContain("TAC-CONST");
    }

    // ------------------------------------------------------------------
    // Failure / edge cases
    // ------------------------------------------------------------------

    @Test
    void scanFailure_returnsEmptyString() throws Exception {
        assertThat(skeletonizer.skeletonize(new File("does/not/exist.cbl"))).isEmpty();
    }

    @Test
    void unstructuredCblFile_returnsEmptyString(@TempDir Path tempDir) throws Exception {
        // a .cbl file without PROGRAM-ID and not a copybook: no declarations
        File f = tempDir.resolve("NoProgram.cbl").toFile();
        Files.writeString(f.toPath(),
                "IDENTIFICATION DIVISION.\n* just a comment\nDATA DIVISION.\n",
                StandardCharsets.UTF_8);
        assertThat(skeletonizer.skeletonize(f)).isEmpty();
    }
}
