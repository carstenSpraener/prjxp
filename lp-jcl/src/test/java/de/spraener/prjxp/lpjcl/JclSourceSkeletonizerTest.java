package de.spraener.prjxp.lpjcl;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class JclSourceSkeletonizerTest {

    private final JclSourceSkeletonizer skeletonizer = new JclSourceSkeletonizer();

    private static File fixture(String name) {
        return new File("src/test/resources/fixtures/jcl/" + name);
    }

    // ------------------------------------------------------------------
    // supports()
    // ------------------------------------------------------------------

    @Test
    void supportsJclPrcProc_caseInsensitive() {
        assertThat(skeletonizer.supports(new File("Foo.jcl"), "jcl")).isTrue();
        assertThat(skeletonizer.supports(new File("Foo.prc"), "prc")).isTrue();
        assertThat(skeletonizer.supports(new File("Foo.proc"), "proc")).isTrue();
        assertThat(skeletonizer.supports(new File("Foo.JCL"), "JCL")).isTrue(); // upper case
        assertThat(skeletonizer.supports(new File("Foo.jcl"), ".jcl")).isTrue(); // leading dot
    }

    @Test
    void doesNotSupportOtherExtensions() {
        assertThat(skeletonizer.supports(new File("Foo.cbl"), "cbl")).isFalse();
        assertThat(skeletonizer.supports(new File("Foo.java"), "java")).isFalse();
        // ending that does not match the file name
        assertThat(skeletonizer.supports(new File("Foo.jcl"), "cbl")).isFalse();
    }

    // ------------------------------------------------------------------
    // Job skeleton
    // ------------------------------------------------------------------

    @Test
    void cardDemo_emitsJobExecAndDdNames() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("CardDemo.jcl"));

        assertThat(skeleton).contains("* job BNKSTMTC");
        assertThat(skeleton).contains("//BNKCSTMT EXEC PGM=IKJEFT01,DYNAMNBR=20");
        assertThat(skeleton).contains("//BNKUPDTE EXEC PGM=BNKUPDTE,REGION=0M");
        assertThat(skeleton).contains("//BNKREPORT EXEC PGM=BNKREPORT");
        assertThat(skeleton).contains("//SYSTSIN DD");
        assertThat(skeleton).contains("//SYSIN DD");
        assertThat(skeleton).contains("//SYSOUT DD");
    }

    @Test
    void cardDemo_omitsPayloadAndOperands() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("CardDemo.jcl"));

        assertThat(skeleton).doesNotContain("CARD 0001/");
        assertThat(skeleton).doesNotContain("SELECT");
        assertThat(skeleton).doesNotContain("/*");
        assertThat(skeleton).doesNotContain("CLASS=A"); // DD operands are stripped
        assertThat(skeleton).doesNotContain("DSN=");
        assertThat(skeleton).doesNotContain("//*"); // comments are omitted
    }

    // ------------------------------------------------------------------
    // Proc skeleton
    // ------------------------------------------------------------------

    @Test
    void proc_emitsProcMarker() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("Proc.prc"));

        assertThat(skeleton).contains("* proc REPROC");
        assertThat(skeleton).contains("//REPCOPY EXEC PGM=IEBGENER");
        assertThat(skeleton).contains("//SYSPRINT DD");
        assertThat(skeleton).doesNotContain("* job");
    }

    // ------------------------------------------------------------------
    // Symbolic skeleton
    // ------------------------------------------------------------------

    @Test
    void symbolic_omitsSetLines() throws Exception {
        String skeleton = skeletonizer.skeletonize(fixture("Symbolic.jcl"));

        assertThat(skeleton).contains("* job SYMJOB");
        assertThat(skeleton).contains("//SYMSTEP1 EXEC PGM=&PGM,REGION=&REGION");
        assertThat(skeleton).doesNotContain("SET");
    }

    // ------------------------------------------------------------------
    // Failure / edge cases
    // ------------------------------------------------------------------

    @Test
    void scanFailure_returnsEmptyString() throws Exception {
        assertThat(skeletonizer.skeletonize(new File("does/not/exist.jcl"))).isEmpty();
    }

    @Test
    void fileWithoutContainer_returnsEmptyString(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("NoJob.jcl").toFile();
        Files.writeString(f.toPath(), "//* just a comment\nsome payload\n", StandardCharsets.UTF_8);
        assertThat(skeletonizer.skeletonize(f)).isEmpty();
    }
}
