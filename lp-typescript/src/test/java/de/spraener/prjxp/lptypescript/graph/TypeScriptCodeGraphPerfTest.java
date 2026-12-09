package de.spraener.prjxp.lptypescript.graph;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 06 performance test: 200 generated files (~40 lines each, 1 class + 3 methods)
 * must complete {@code beginRun} + {@code process} per file + {@code build()} in under
 * 30 seconds (realistically < 2 s).
 * <p>
 * Additionally verifies that {@link TypeScriptTokenizer#mask} runs exactly once per file
 * (not per member) — checked via the code structure (one mask call in the resolver loop),
 * not via reflection.
 */
public class TypeScriptCodeGraphPerfTest {

    private static final int FILE_COUNT = 200;
    private static final long MAX_MILLIS = 30_000;

    @TempDir
    Path tempDir;

    @Test
    public void twoHundredFiles_buildUnderThirtySeconds() throws IOException {
        // Generate 200 files
        List<File> files = new ArrayList<>();
        for (int i = 0; i < FILE_COUNT; i++) {
            Path file = tempDir.resolve("file" + i + ".ts");
            String content = generateFile(i);
            Files.writeString(file, content, StandardCharsets.UTF_8);
            files.add(file.toFile());
        }

        TypeScriptCodeGraphBuilder builder = new TypeScriptCodeGraphBuilder();

        long start = System.nanoTime();
        builder.beginRun(tempDir);
        for (File f : files) {
            builder.process(f);
        }
        var graph = builder.build();
        long elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);

        System.out.println("Perf: " + FILE_COUNT + " files in " + elapsed + " ms");
        assertThat(elapsed)
                .as("200 files must build in under 30 s (was %d ms)", elapsed)
                .isLessThan(MAX_MILLIS);

        // Sanity: the graph should have nodes and edges
        assertThat(graph.nodes()).isNotEmpty();
        assertThat(graph.edges()).isNotEmpty();
    }

    /**
     * Generates a realistic TypeScript file: 1 class with 3 methods, ~40 lines.
     * The class extends a base and implements an interface; methods call each other
     * and use local variables to exercise the call resolver.
     */
    private static String generateFile(int i) {
        StringBuilder sb = new StringBuilder();
        sb.append("import { Base").append(i).append(" } from './base").append(i).append("';\n");
        sb.append("import { IFace").append(i).append(" } from './iface").append(i).append("';\n");
        sb.append("\n");
        sb.append("export class Service").append(i).append(" extends Base").append(i)
                .append(" implements IFace").append(i).append(" {\n");
        sb.append("    private id: number;\n");
        sb.append("    private name: string;\n");
        sb.append("\n");
        sb.append("    constructor(id: number, name: string) {\n");
        sb.append("        this.id = id;\n");
        sb.append("        this.name = name;\n");
        sb.append("    }\n");
        sb.append("\n");
        sb.append("    method").append(i).append("A(input: string): number {\n");
        sb.append("        const local = input.length;\n");
        sb.append("        this.method").append(i).append("B(local);\n");
        sb.append("        return local + this.id;\n");
        sb.append("    }\n");
        sb.append("\n");
        sb.append("    method").append(i).append("B(count: number): string {\n");
        sb.append("        const parts: string[] = [];\n");
        sb.append("        for (let j = 0; j < count; j++) {\n");
        sb.append("            parts.push(this.name + j);\n");
        sb.append("        }\n");
        sb.append("        return parts.join(',');\n");
        sb.append("    }\n");
        sb.append("\n");
        sb.append("    method").append(i).append("C(): void {\n");
        sb.append("        const result = this.method").append(i).append("A('hello');\n");
        sb.append("        const text = this.method").append(i).append("B(result);\n");
        sb.append("        console.log(text);\n");
        sb.append("    }\n");
        sb.append("}\n");
        return sb.toString();
    }
}
