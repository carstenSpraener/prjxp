package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.model.PxChunk;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Freezes the complete {@link TypeScriptCodeChunker} output — every chunk of every fixture,
 * in emission order — as a golden file ({@code ts/golden/chunker-output.txt}).
 * <p>
 * The golden file was generated with the pre-refactor chunker. The syntax-extraction refactor
 * (Phase 01) must keep this test green <b>without any change to the golden file</b>: a failure
 * here means the refactor changed chunk output, not that the golden file is stale.
 * <p>
 * To (re)generate the golden file, run the test with
 * {@code -Dchunker.snapshot.write=true} and review the result manually.
 */
public class ChunkerOutputSnapshotTest {

    private static final String GOLDEN_RELATIVE_PATH = "ts/golden/chunker-output.txt";
    private static final String WRITE_PROPERTY = "chunker.snapshot.write";

    /** The fixtures in the fixed order they appear in the golden file. */
    private static final List<String> FIXTURES = List.of(
            "ts/simple-test.ts",
            "ts/benutzer-data-service.ts",
            "ts/snapshot/multiclass.ts",
            "ts/snapshot/functions.ts",
            "ts/snapshot/oddities.ts",
            "ts/snapshot/empty.ts",
            // Phase 06: additive fixtures (export default, BOM)
            "ts/hardening/export-default.ts",
            "ts/hardening/bom.ts"
    );

    @Test
    public void chunkerOutputMatchesGoldenFile() throws Exception {
        List<String> actual = renderSnapshot();
        Path goldenPath = Path.of("src", "test", "resources", GOLDEN_RELATIVE_PATH);

        if (Boolean.getBoolean(WRITE_PROPERTY)) {
            Files.createDirectories(goldenPath.getParent());
            Files.write(goldenPath, actual, StandardCharsets.UTF_8);
            return;
        }

        if (!Files.exists(goldenPath)) {
            throw new AssertionError("Golden file missing: " + goldenPath
                    + " — run the test with -D" + WRITE_PROPERTY + "=true to generate it");
        }
        List<String> expected = Files.readAllLines(goldenPath, StandardCharsets.UTF_8);

        int max = Math.max(expected.size(), actual.size());
        for (int i = 0; i < max; i++) {
            String expLine = i < expected.size() ? expected.get(i) : "<missing line>";
            String actLine = i < actual.size() ? actual.get(i) : "<missing line>";
            assertThat(actLine)
                    .as("snapshot line %d", i + 1)
                    .isEqualTo(expLine);
        }
    }

    /** Serializes every chunk of every fixture in emission order. */
    private List<String> renderSnapshot() {
        TypeScriptCodeChunker chunker = new TypeScriptCodeChunker(1300, 100);
        List<String> out = new ArrayList<>();
        for (String fixture : FIXTURES) {
            File file = new File(getClass().getResource("/" + fixture).getFile());
            out.add("FILE=" + fixture);
            for (PxChunk chunk : chunker.chunk(file).toList()) {
                out.add("CHUNK|"
                        + nullToMarker(chunk.getId()) + "|"
                        + nullToMarker(chunk.getParent()) + "|"
                        + nullToMarker(chunk.getMetadata().get(TypeScriptCodeChunker.MDKEY_CODESECTION)) + "|"
                        + nullToMarker(chunk.getFromLine()) + "|"
                        + nullToMarker(chunk.getToLine()) + "|"
                        + chunk.getPart() + "|"
                        + chunk.getTotal() + "|"
                        + chunk.getSize() + "|"
                        + escape(chunk.getContent()));
            }
        }
        return out;
    }

    private static String nullToMarker(String value) {
        return value == null ? "<null>" : value;
    }

    /** Escapes backslash, line feed and carriage return so each chunk fits on one line. */
    private static String escape(String content) {
        if (content == null) {
            return "<null>";
        }
        StringBuilder sb = new StringBuilder(content.length());
        for (int i = 0; i < content.length(); i++) {
            char c = content.charAt(i);
            if (c == '\\') {
                sb.append("\\\\");
            } else if (c == '\n') {
                sb.append("\\n");
            } else if (c == '\r') {
                sb.append("\\r");
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
