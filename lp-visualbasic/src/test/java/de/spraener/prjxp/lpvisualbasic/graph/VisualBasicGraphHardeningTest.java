package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.GraphNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 06 graph hardening: the builder must survive malformed input without throwing
 * (phase document §2.5) and must stay inside the performance envelope (§4: a 200-file project
 * of 1 600 types builds in well under 30 s).
 */
public class VisualBasicGraphHardeningTest {

    // ---------------------------------------------------------------------
    // §2.5 Robustness (graph level)
    // ---------------------------------------------------------------------

    @Test
    public void emptyFileBuildsAnEmptyGraphWithoutException(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("Empty.vb");
        Files.writeString(file, "", StandardCharsets.UTF_8);

        CodeGraph graph = build(tmp, List.of(file));   // must not throw

        // whatever nodes are found are returned: the synthesized IMPLICIT unit, no edges
        assertThat(graph.edges()).isEmpty();
        assertThat(graph.nodes()).allSatisfy(n -> assertThat(n.id()).isEqualTo("Empty"));
    }

    @Test
    public void commentOnlyFileBuildsWithoutException(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("Comments.vb");
        Files.writeString(file, "' only a comment\nRem another\n", StandardCharsets.UTF_8);

        CodeGraph graph = build(tmp, List.of(file));   // must not throw

        assertThat(graph).isNotNull();
    }

    @Test
    public void unclosedClassBuildsTheFoundNodesWithoutException(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("Broken.vb");
        Files.writeString(file,
                "Public Class Broken\n"
                        + "    Public Sub Work()\n"
                        + "        Dim x As Integer\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(tmp, List.of(file));   // must not throw

        assertThat(graph.nodeById()).containsKey("Broken.Broken");
    }

    @Test
    public void memberWithoutEndSubEndsAtEofWithoutCrash(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("C.vb");
        Files.writeString(file,
                "Public Class C\n"
                        + "    Sub Broken()\n"
                        + "        Dim x As Integer\n"
                        + "        x = 1\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(tmp, List.of(file));   // must not throw

        assertThat(graph.nodeById()).containsKey("C.C.Broken");
    }

    @Test
    public void resolverCycleTerminatesAndBuilds(@TempDir Path tmp) throws IOException {
        Path a = tmp.resolve("A.vb");
        Path b = tmp.resolve("B.vb");
        Files.writeString(a,
                "Public Class A\n"
                        + "    Inherits B\n"
                        + "    Public Sub Work()\n"
                        + "        Dim x As Integer\n"
                        + "    End Sub\n"
                        + "End Class\n",
                StandardCharsets.UTF_8);
        Files.writeString(b,
                "Public Class B\n"
                        + "    Inherits A\n"
                        + "End Class\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(tmp, List.of(a, b));   // must terminate, not throw

        assertThat(graph.nodeById()).containsKeys("A.A", "B.B");
    }

    @Test
    public void partialClassStillMergesAfterTheHardeningChanges(@TempDir Path tmp) throws IOException {
        Path form1 = tmp.resolve("Form1.vb");
        Path designer = tmp.resolve("Form1.Designer.vb");
        Files.writeString(form1,
                "Partial Class Form1\n"
                        + "    Public Sub ShowIt()\n"
                        + "    End Sub\n"
                        + "End Class\n",
                StandardCharsets.UTF_8);
        Files.writeString(designer,
                "Partial Class Form1\n"
                        + "    Private Sub InitializeComponent()\n"
                        + "    End Sub\n"
                        + "End Class\n",
                StandardCharsets.UTF_8);

        CodeGraph graph = build(tmp, List.of(form1, designer));

        assertThat(graph.nodeById()).containsKey("Form1.Form1");
        assertThat(graph.nodes()).filteredOn(n -> n.id().equals("Form1.Form1")).hasSize(1);
        assertThat(graph.nodeById()).containsKeys("Form1.Form1.ShowIt", "Form1.Form1.InitializeComponent");
    }

    // ---------------------------------------------------------------------
    // §4 Performance
    // ---------------------------------------------------------------------

    @Test
    public void twoHundredFileProjectBuildsInUnderThirtySeconds(@TempDir Path tmp) throws IOException {
        List<Path> files = generateProject(tmp, 200);

        VisualBasicCodeGraphBuilder builder = new VisualBasicCodeGraphBuilder();
        builder.beginRun(tmp);
        for (Path file : files) {
            builder.process(file.toFile());
        }

        long start = System.nanoTime();
        CodeGraph graph = builder.build();
        long millis = (System.nanoTime() - start) / 1_000_000;

        long typeNodes = graph.nodes().stream().filter(n -> !n.isMethod()).count();
        System.out.println("PERF: 200-file project (1600 types) built in " + millis + " ms, typeNodes=" + typeNodes);

        assertThat(typeNodes).as("200 files x 8 types = 1600 type nodes").isEqualTo(1600L);
        assertThat(millis).as("build() must finish in under 30 s on CI hardware").isLessThan(30_000L);
    }

    /**
     * Generates {@code fileCount} {@code .vb} files, each declaring 8 types (a chain of
     * {@code Inherits} plus a couple of members with calls), ~120 lines per file.
     */
    private List<Path> generateProject(Path tmp, int fileCount) throws IOException {
        List<Path> files = new java.util.ArrayList<>(fileCount);
        for (int f = 0; f < fileCount; f++) {
            StringBuilder sb = new StringBuilder();
            for (int t = 0; t < 8; t++) {
                String name = "T" + f + "_" + t;
                String superName = t == 0 ? null : "T" + f + "_" + (t - 1);
                sb.append("Public Class ").append(name).append('\n');
                if (superName != null) {
                    sb.append("    Inherits ").append(superName).append('\n');
                }
                sb.append("    Private counter As Integer\n");
                for (int m = 0; m < 3; m++) {
                    sb.append("    Public Function M").append(m).append("(id As Integer) As String\n");
                    sb.append("        Dim x As Integer\n");
                    sb.append("        x = id\n");
                    if (m < 2) {
                        sb.append("        M").append(m + 1).append("(x)\n");
                    }
                    sb.append("        Return \"").append(name).append("\"\n");
                    sb.append("    End Function\n");
                }
                sb.append("End Class\n");
            }
            Path file = tmp.resolve("File" + f + ".vb");
            Files.writeString(file, sb.toString(), StandardCharsets.UTF_8);
            files.add(file);
        }
        return files;
    }

    // ---------------------------------------------------------------------
    // helpers
    // ---------------------------------------------------------------------

    private CodeGraph build(Path root, List<Path> files) {
        VisualBasicCodeGraphBuilder builder = new VisualBasicCodeGraphBuilder();
        builder.beginRun(root);
        for (Path file : files) {
            builder.process(file.toFile());
        }
        return builder.build();
    }
}
