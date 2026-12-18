package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Performance guard of the phase document: a VB file of 2 000 lines must resolve in well under
 * a second. The guard is a regression test against per-line {@code Pattern} compilation and
 * per-member re-tokenization of the whole file; the bound is generous so the test stays stable
 * on slow machines.
 */
public class VisualBasicCallResolverPerformanceTest {

    private static final int MEMBER_COUNT = 400;

    @Test
    public void twoThousandLineFileResolvesInWellUnderASecond(@TempDir Path tmp) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("Class Big\n");
        for (int i = 0; i < MEMBER_COUNT; i++) {
            sb.append("    Sub M").append(i).append("()\n");
            sb.append("        Dim x As Integer\n");
            sb.append("        x = ").append(i).append("\n");
            sb.append("        M").append((i + 1) % MEMBER_COUNT).append("()\n");
            sb.append("    End Sub\n");
        }
        sb.append("End Class\n");
        Path file = tmp.resolve("Big.vb");
        Files.writeString(file, sb.toString());
        assertThat(file.toFile()).isNotNull();

        VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();
        VisualBasicFileModel model = scanner.scan(file.toFile());
        assertThat(model.lines()).hasSize(2002);   // the 2 000-line file of the phase document

        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(List.of(model), List.of("Big.vb"));
        VisualBasicCallResolver uut = new VisualBasicCallResolver(index, new VisualBasicTypeResolver(index));

        long start = System.nanoTime();
        List<GraphEdge> edges = uut.resolve();
        long millis = (System.nanoTime() - start) / 1_000_000;

        System.out.println("PERF: 2000-line file resolved in " + millis + " ms, edges=" + edges.size());
        assertThat(millis).as("2000-line file must resolve in well under a second").isLessThan(1000L);
        assertThat(edges).hasSize(MEMBER_COUNT);   // every M(i) calls M(i+1)
    }
}
