package de.spraener.prjxp.lpjcl.syntax;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class JclStructureScannerTest {

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/jcl/" + name);
    }

    private JclFileModel writeAndScan(@TempDir Path tempDir, String content) throws IOException {
        File f = tempDir.resolve("Scan.jcl").toFile();
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);
        return new JclStructureScanner().scan(f);
    }

    // ------------------------------------------------------------------ CardDemo.jcl

    @Test
    void cardDemo_oneContainerThreeSteps() {
        JclFileModel model = new JclStructureScanner().scan(fixture("CardDemo.jcl"));

        assertThat(model.containers()).hasSize(1);
        JclContainer job = model.containers().get(0);
        assertThat(job.name()).isEqualTo("BNKSTMTC");
        assertThat(job.proc()).isFalse();
        assertThat(job.fromLine()).isEqualTo(1); // the JOB card (0-based)
        assertThat(job.toLine()).isEqualTo(13); // EOF
        assertThat(job.steps()).hasSize(3);
    }

    @Test
    void cardDemo_stepRangesIncludeDdsAndPayload() {
        JclFileModel model = new JclStructureScanner().scan(fixture("CardDemo.jcl"));
        List<JclStep> steps = model.containers().get(0).steps();

        JclStep first = steps.get(0);
        assertThat(first.name()).isEqualTo("BNKCSTMT");
        assertThat(first.program()).isEqualTo("IKJEFT01");
        assertThat(first.proc()).isNull();
        assertThat(first.fromLine()).isEqualTo(2); // the EXEC line
        assertThat(first.toLine()).isEqualTo(7);  // up to the line before the next EXEC
        assertThat(first.dds()).extracting(JclDd::name).containsExactly("SYSTSIN", "SYSPRINT");

        JclStep second = steps.get(1);
        assertThat(second.name()).isEqualTo("BNKUPDTE");
        assertThat(second.program()).isEqualTo("BNKUPDTE");
        assertThat(second.fromLine()).isEqualTo(8);
        assertThat(second.toLine()).isEqualTo(10);
        assertThat(second.dds()).extracting(JclDd::name).containsExactly("SYSIN", "SYSOUT");

        JclStep third = steps.get(2);
        assertThat(third.name()).isEqualTo("BNKREPORT");
        assertThat(third.program()).isEqualTo("BNKREPORT");
        assertThat(third.fromLine()).isEqualTo(11);
        assertThat(third.toLine()).isEqualTo(13);
        assertThat(third.dds()).extracting(JclDd::name).containsExactly("SYSPRINT", "SYSOUT");
    }

    @Test
    void cardDemo_ddOperandsAreCaptured() {
        JclFileModel model = new JclStructureScanner().scan(fixture("CardDemo.jcl"));
        JclStep second = model.containers().get(0).steps().get(1);
        assertThat(second.dds().get(0).operands()).isEqualTo("DSN=BNK.CARDIN,DISP=SHR");
    }

    // ------------------------------------------------------------------ Proc.prc

    @Test
    void procProcPendBlock() {
        JclFileModel model = new JclStructureScanner().scan(fixture("Proc.prc"));

        assertThat(model.containers()).hasSize(1);
        JclContainer proc = model.containers().get(0);
        assertThat(proc.name()).isEqualTo("REPROC");
        assertThat(proc.proc()).isTrue();
        assertThat(proc.fromLine()).isEqualTo(1); // the PROC card
        assertThat(proc.toLine()).isEqualTo(4);  // the PEND line
        assertThat(proc.steps()).hasSize(1);

        JclStep step = proc.steps().get(0);
        assertThat(step.name()).isEqualTo("REPCOPY");
        assertThat(step.program()).isEqualTo("IEBGENER");
        assertThat(step.fromLine()).isEqualTo(2);
        assertThat(step.toLine()).isEqualTo(3); // up to the line before PEND
        assertThat(step.dds()).extracting(JclDd::name).containsExactly("SYSPRINT");
    }

    // ------------------------------------------------------------------ Symbolic.jcl

    @Test
    void symbolic_setsCollectedWithLines() {
        JclFileModel model = new JclStructureScanner().scan(fixture("Symbolic.jcl"));

        assertThat(model.sets()).hasSize(4);
        assertThat(model.sets())
                .extracting(JclSet::name, JclSet::value, JclSet::line)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple("PGM", "BNKUPDTE", 2),
                        org.assertj.core.groups.Tuple.tuple("REGION", "0M", 3),
                        org.assertj.core.groups.Tuple.tuple("CHAIN", "&TARGET", 4),
                        org.assertj.core.groups.Tuple.tuple("TARGET", "BNKREPORT", 5));
    }

    @Test
    void symbolic_execValuesAreSymbolic() {
        JclFileModel model = new JclStructureScanner().scan(fixture("Symbolic.jcl"));
        List<JclStep> steps = model.containers().get(0).steps();

        assertThat(steps).hasSize(3);
        assertThat(steps.get(0).program()).isEqualTo("&PGM");
        assertThat(steps.get(1).program()).isEqualTo("&UNKNOWN");
        assertThat(steps.get(2).program()).isEqualTo("&CHAIN");
    }

    // ------------------------------------------------------------------ synthetic cases

    @Test
    void labellessExecGetsFallbackStepName(@TempDir Path tempDir) throws IOException {
        JclFileModel model = writeAndScan(tempDir,
                "//MYJOB JOB (001),RUN\n"
                        + "// EXEC PGM=A\n"
                        + "// EXEC PGM=B\n");

        assertThat(model.containers().get(0).steps())
                .extracting(JclStep::name)
                .containsExactly("STEP1", "STEP2");
    }

    @Test
    void ddBeforeFirstExecIsIgnoredByStepModel(@TempDir Path tempDir) throws IOException {
        JclFileModel model = writeAndScan(tempDir,
                "//MYJOB JOB (001),RUN\n"
                        + "//SYSLIB DD DSN=X\n"
                        + "//STEP01 EXEC PGM=A\n"
                        + "//SYSPRINT DD CLASS=A\n");

        assertThat(model.containers().get(0).steps()).hasSize(1);
        assertThat(model.containers().get(0).steps().get(0).dds())
                .extracting(JclDd::name)
                .containsExactly("SYSPRINT"); // the SYSLIB DD (before the EXEC) is not attached
    }

    @Test
    void jobWithoutLabelFallsBackToFileBase(@TempDir Path tempDir) throws IOException {
        File f = tempDir.resolve("MyJob.jcl").toFile();
        Files.writeString(f.toPath(), "// JOB (001),RUN\n// EXEC PGM=A\n", StandardCharsets.UTF_8);
        JclFileModel model = new JclStructureScanner().scan(f);

        assertThat(model.containers().get(0).name()).isEqualTo("MYJOB");
    }

    @Test
    void multipleContainersPerFile(@TempDir Path tempDir) throws IOException {
        JclFileModel model = writeAndScan(tempDir,
                "//JOB1 JOB (001),RUN\n"
                        + "//S1 EXEC PGM=A\n"
                        + "//JOB2 JOB (002),RUN\n"
                        + "//S2 EXEC PGM=B\n");

        assertThat(model.containers()).hasSize(2);
        assertThat(model.containers().get(0).name()).isEqualTo("JOB1");
        assertThat(model.containers().get(0).fromLine()).isEqualTo(0);
        assertThat(model.containers().get(0).toLine()).isEqualTo(1); // up to the line before JOB2
        assertThat(model.containers().get(1).name()).isEqualTo("JOB2");
        assertThat(model.containers().get(1).fromLine()).isEqualTo(2);
        assertThat(model.containers().get(1).toLine()).isEqualTo(3); // EOF
    }

    @Test
    void includeMemberIsCollected(@TempDir Path tempDir) throws IOException {
        JclFileModel model = writeAndScan(tempDir,
                "//MYJOB JOB (001),RUN\n"
                        + "// INCLUDE MEMBER=MYPROC\n"
                        + "//S1 EXEC PGM=A\n");

        assertThat(model.includes()).hasSize(1);
        assertThat(model.includes().get(0).member()).isEqualTo("MYPROC");
        assertThat(model.includes().get(0).line()).isEqualTo(1);
    }

    @Test
    void fileWithoutContainerHasNoContainers(@TempDir Path tempDir) throws IOException {
        JclFileModel model = writeAndScan(tempDir,
                "//* just a comment\n"
                        + "some payload\n");

        assertThat(model.containers()).isEmpty();
        assertThat(model.sets()).isEmpty();
        assertThat(model.includes()).isEmpty();
    }

    @Test
    void unreadableFileYieldsEmptyModel(@TempDir Path tempDir) {
        File missing = tempDir.resolve("missing.jcl").toFile();
        JclFileModel model = new JclStructureScanner().scan(missing);

        assertThat(model.rawLines()).isEmpty();
        assertThat(model.containers()).isEmpty();
    }

    @Test
    void procStepProcParamIsCaptured(@TempDir Path tempDir) throws IOException {
        JclFileModel model = writeAndScan(tempDir,
                "//MYJOB JOB (001),RUN\n"
                        + "//S1 EXEC PROC=REPROC,PARM=X\n");

        assertThat(model.containers().get(0).steps().get(0).proc()).isEqualTo("REPROC");
        assertThat(model.containers().get(0).steps().get(0).program()).isNull();
    }
}
