package de.spraener.prjxp.lpcobol.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class CobolStructureScannerTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/cobol/" + name);
    }

    @Test
    void scansFixedProgram() {
        CobolFileModel model = new CobolStructureScanner().scan(fixture("FixedProgram.cbl"));
        assertThat(model.source().format()).isEqualTo(CobolFormat.FIXED);
        assertThat(model.programs()).hasSize(1);

        CobolProgram p = model.programs().get(0);
        assertThat(p.name()).isEqualTo("TACARA");
        assertThat(p.fromLine()).isEqualTo(3);
        assertThat(p.toLine()).isEqualTo(42); // END PROGRAM line, inclusive

        assertThat(p.paragraphs()).containsExactly(
                new CobolParagraph("MAIN", 20, 37),
                new CobolParagraph("SETUP-1", 38, 39),
                new CobolParagraph("SETUP-2", 40, 41));

        assertThat(p.records()).containsExactly(
                new CobolRecord("TAC-RECORD", 1, 9, 11),
                new CobolRecord("TAC-REDEF", 1, 12, 13));

        assertThat(p.copies()).containsExactly(
                new CobolCopyRef("TACREC", 21),
                new CobolCopyRef("TACREC", 24));

        assertThat(p.refs()).containsExactly(
                new CobolProgramRef("SETUP-1", CobolRefKind.PERFORM, 22, false),
                new CobolProgramRef("SETUP-2", CobolRefKind.GOTO, 23, false),
                new CobolProgramRef("TACMENU", CobolRefKind.XCTL, 29, true),
                new CobolProgramRef("WS-PGM", CobolRefKind.LINK, 33, false),
                new CobolProgramRef("CBLTDLI", CobolRefKind.CALL, 36, true),
                new CobolProgramRef("WS-PGM", CobolRefKind.CALL, 37, false));

        assertThat(p.moves()).containsExactly(
                new CobolMoveLiteral("WS-PGM", "TACMENU", 25),
                new CobolMoveLiteral("WS-OTHER", "OTHER", 27),
                new CobolMoveLiteral("WS-OTHER", "INIT", 39));

        assertThat(p.moveTargets()).containsExactly(
                new CobolMoveTarget("WS-PGM", 25),
                new CobolMoveTarget("WS-OTHER", 27),
                new CobolMoveTarget("WS-CONTEXT", 28),
                new CobolMoveTarget("WS-OTHER", 39));
    }

    @Test
    void scansFreeProgram() {
        CobolFileModel model = new CobolStructureScanner().scan(fixture("FreeProgram.cbl"));
        assertThat(model.source().format()).isEqualTo(CobolFormat.FREE);
        assertThat(model.programs()).hasSize(1);

        CobolProgram p = model.programs().get(0);
        assertThat(p.name()).isEqualTo("FREEPROG");
        assertThat(p.fromLine()).isEqualTo(2);
        assertThat(p.toLine()).isEqualTo(14);

        assertThat(p.paragraphs()).containsExactly(
                new CobolParagraph("MAIN", 8, 11),
                new CobolParagraph("WORK", 12, 13));

        assertThat(p.records()).containsExactly(new CobolRecord("WS-RECORD", 1, 5, 6));

        assertThat(p.refs()).containsExactly(
                new CobolProgramRef("WORK", CobolRefKind.PERFORM, 10, false),
                new CobolProgramRef("HELPER", CobolRefKind.CALL, 11, true));

        assertThat(p.moves()).containsExactly(new CobolMoveLiteral("WS-PGM", "HELLO", 9));
        assertThat(p.moveTargets()).containsExactly(new CobolMoveTarget("WS-PGM", 9));
    }

    @Test
    void wrappedThroughValuesClauseIsNotARecord() {
        CobolFileModel model = new CobolStructureScanner().scan(fixture("ThroughContinuation.cbl"));
        CobolProgram p = model.programs().get(0);
        // The "1 THROUGH 12." line wraps the 88-level VALUES clause (the previous line does
        // not end with a period), so it is a continuation, not a level-01 record named THROUGH.
        assertThat(p.records()).containsExactly(new CobolRecord("WS-RECORD", 1, 9, 12));
    }

    @Test
    void scansMultiProgramFile() {
        CobolFileModel model = new CobolStructureScanner().scan(fixture("MultiProgram.cbl"));
        assertThat(model.source().format()).isEqualTo(CobolFormat.FREE);
        assertThat(model.programs()).hasSize(2);

        CobolProgram one = model.programs().get(0);
        assertThat(one.name()).isEqualTo("PROG-ONE");
        assertThat(one.fromLine()).isEqualTo(1);
        assertThat(one.toLine()).isEqualTo(10); // END PROGRAM line, inclusive
        assertThat(one.records()).containsExactly(new CobolRecord("WS-A", 1, 4, 4));
        assertThat(one.paragraphs()).containsExactly(
                new CobolParagraph("MAIN", 6, 7),
                new CobolParagraph("SUB", 8, 9));
        assertThat(one.refs()).containsExactly(
                new CobolProgramRef("SUB", CobolRefKind.PERFORM, 7, false));

        CobolProgram two = model.programs().get(1);
        assertThat(two.name()).isEqualTo("PROG-TWO");
        assertThat(two.fromLine()).isEqualTo(13);
        assertThat(two.toLine()).isEqualTo(19);
        assertThat(two.paragraphs()).containsExactly(
                new CobolParagraph("MAIN", 15, 16),
                new CobolParagraph("DONE", 17, 18));
        assertThat(two.refs()).containsExactly(
                new CobolProgramRef("DONE", CobolRefKind.GOTO, 16, false));
    }

    @Test
    void copybookWithoutProgramIdYieldsEmptyProgramList() {
        CobolFileModel model = new CobolStructureScanner().scan(fixture("FixedCopybook.cpy"));
        assertThat(model.source().format()).isEqualTo(CobolFormat.FIXED);
        assertThat(model.programs()).isEmpty();
    }

    @Test
    void programIdWithTheNameOnTheFollowingLineIsFound() {
        CobolFileModel model = new CobolStructureScanner().scan(fixture("SplitProgramId.cbl"));
        assertThat(model.programs()).hasSize(1);
        CobolProgram program = model.programs().get(0);
        assertThat(program.name()).isEqualTo("SPLITPGM");
        assertThat(program.paragraphs()).extracting(p -> p.name()).containsExactly("MAIN-PARA");
        assertThat(program.records()).extracting(r -> r.name()).containsExactly("WS-COUNTER");
    }

    @Test
    void crlfAndLfVersionsProduceIdenticalModels(@TempDir Path tempDir) throws IOException {
        Path lf = fixture("FixedProgram.cbl").toPath();
        String content = Files.readString(lf, StandardCharsets.UTF_8).replace("\n", "\r\n");
        Path crlf = tempDir.resolve("FixedProgramCrlf.cbl");
        Files.writeString(crlf, content, StandardCharsets.UTF_8);
        CobolStructureScanner scanner = new CobolStructureScanner();
        CobolFileModel lfModel = scanner.scan(lf.toFile());
        CobolFileModel crlfModel = scanner.scan(crlf.toFile());
        assertThat(crlfModel.source().format()).isEqualTo(lfModel.source().format());
        assertThat(crlfModel.source().rawLines()).containsExactly(lfModel.source().rawLines());
        assertThat(crlfModel.source().codeLines()).isEqualTo(lfModel.source().codeLines());
        assertThat(crlfModel.programs()).isEqualTo(lfModel.programs());
    }
}
