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

class JclSourceReaderTest {

    private JclSource read(@TempDir Path tempDir, String content) throws IOException {
        File f = tempDir.resolve("Test.jcl").toFile();
        Files.writeString(f.toPath(), content, StandardCharsets.UTF_8);
        return new JclSourceReader().read(f);
    }

    @Test
    void continuationExtendsPreviousStatement(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//BNKJOB JOB (001),'ACCT',RUN\n"
                        + "//  TIME=SHIFT,REGION=0M\n"
                        + "//STEP01 EXEC PGM=BNK\n");

        assertThat(source.statements()).hasSize(2);
        JclStatement job = source.statements().get(0);
        assertThat(job.label()).isEqualTo("BNKJOB");
        assertThat(job.operation()).isEqualTo("JOB");
        assertThat(job.operands()).isEqualTo("(001),'ACCT',RUN TIME=SHIFT,REGION=0M");
        assertThat(job.fromLine()).isEqualTo(0);
        assertThat(job.toLine()).isEqualTo(1); // extended over the continuation

        JclStatement exec = source.statements().get(1);
        assertThat(exec.label()).isEqualTo("STEP01");
        assertThat(exec.operation()).isEqualTo("EXEC");
        assertThat(exec.operands()).isEqualTo("PGM=BNK");
    }

    @Test
    void labellessExecIsNewStatement(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//BNKJOB JOB (001),RUN\n"
                        + "// EXEC PGM=IKJEFT01\n"
                        + "//  DYNAMNBR=20\n");

        assertThat(source.statements()).hasSize(2);
        JclStatement exec = source.statements().get(1);
        assertThat(exec.label()).isEmpty();
        assertThat(exec.operation()).isEqualTo("EXEC");
        // the continuation (first token DYNAMNBR=20 is not an operation) extends the EXEC
        assertThat(exec.operands()).isEqualTo("PGM=IKJEFT01 DYNAMNBR=20");
        assertThat(exec.toLine()).isEqualTo(2);
    }

    @Test
    void labellessProcIsNewStatement(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//REPROC PROC LIST=ALL\n"
                        + "// PROC\n");

        assertThat(source.statements()).hasSize(2);
        assertThat(source.statements().get(1).operation()).isEqualTo("PROC");
        assertThat(source.statements().get(1).label()).isEmpty();
    }

    @Test
    void commentLinesAreNotStatements(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//* a comment\n"
                        + "//BNKJOB JOB (001),RUN\n"
                        + "//* another comment\n");

        assertThat(source.statements()).hasSize(1);
        assertThat(source.statements().get(0).operation()).isEqualTo("JOB");
        assertThat(source.rawLines()).hasSize(3); // raw lines are kept unchanged
    }

    @Test
    void sysinPayloadIsNotAStatement(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//BNKJOB JOB (001),RUN\n"
                        + "//STEP01 EXEC PGM=IKJEFT01\n"
                        + "//SYSTSIN DD\n"
                        + "CARD 0001/\n"
                        + "  SELECT 1;\n"
                        + "/*\n");

        assertThat(source.statements()).hasSize(3);
        assertThat(source.statements())
                .extracting(JclStatement::operation)
                .containsExactly("JOB", "EXEC", "DD");
        assertThat(source.rawLines()).hasSize(6); // payload lines stay in rawLines
    }

    @Test
    void continuationWithNoPreviousStatementIsLabelless(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//  TIME=SHIFT\n"
                        + "//BNKJOB JOB (001),RUN\n");

        assertThat(source.statements()).hasSize(2);
        JclStatement first = source.statements().get(0);
        assertThat(first.label()).isEmpty();
        // the whole remainder becomes the (non-keyword) operation; the scanner ignores it
        assertThat(first.operation()).isEqualTo("TIME=SHIFT");
        assertThat(first.operands()).isEmpty();
    }

    @Test
    void labeledStatementParsesLabelOperationOperands(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir,
                "//SYSPRINT DD CLASS=A,VLABEL=OUT\n");

        assertThat(source.statements()).hasSize(1);
        JclStatement dd = source.statements().get(0);
        assertThat(dd.label()).isEqualTo("SYSPRINT");
        assertThat(dd.operation()).isEqualTo("DD");
        assertThat(dd.operands()).isEqualTo("CLASS=A,VLABEL=OUT");
    }

    @Test
    void labelOnlyLineHasEmptyOperation(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir, "//PEND\n");

        assertThat(source.statements()).hasSize(1);
        assertThat(source.statements().get(0).label()).isEqualTo("PEND");
        assertThat(source.statements().get(0).operation()).isEmpty();
    }

    @Test
    void operationIsUpperCased(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir, "//bnkjob job (001),run\n");

        assertThat(source.statements().get(0).operation()).isEqualTo("JOB");
        assertThat(source.statements().get(0).label()).isEqualTo("bnkjob"); // label keeps its case
    }

    @Test
    void rawLinesAreUnchanged(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir, "//BNKJOB JOB (001),RUN\n//* c\n");

        assertThat(source.rawLines()).containsExactly("//BNKJOB JOB (001),RUN", "//* c");
    }

    @Test
    void trailingNewlineYieldsNoPhantomLine(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir, "//BNKJOB JOB (001),RUN\n");

        assertThat(source.rawLines()).hasSize(1);
    }

    @Test
    void emptyFileHasNoStatements(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir, "");

        assertThat(source.rawLines()).isEmpty();
        assertThat(source.statements()).isEmpty();
    }

    @Test
    void operationsSetContainsTheKeywords() {
        assertThat(JclSourceReader.OPERATIONS).contains(
                "JOB", "EXEC", "DD", "PROC", "PEND", "SET", "INCLUDE", "JCLLIB",
                "IF", "THEN", "ELSE", "ENDIF", "OUTPUT", "EXPORT", "COMMENT", "NULL");
    }

    @Test
    void stripTrailingEmptyDropsOnlyTheTrailingEmptyElement() {
        assertThat(JclSourceReader.stripTrailingEmpty(new String[]{"a", "b", ""}))
                .containsExactly("a", "b");
        assertThat(JclSourceReader.stripTrailingEmpty(new String[]{"a", "b"}))
                .containsExactly("a", "b");
        assertThat(JclSourceReader.stripTrailingEmpty(new String[]{})).isEmpty();
    }

    @Test
    void sourceRecordExposesLinesAndStatements(@TempDir Path tempDir) throws IOException {
        JclSource source = read(tempDir, "//A JOB X\n//B EXEC PGM=Y\n");
        List<JclStatement> statements = source.statements();
        assertThat(statements).hasSize(2);
        assertThat(source.rawLines().length).isEqualTo(2);
    }
}
