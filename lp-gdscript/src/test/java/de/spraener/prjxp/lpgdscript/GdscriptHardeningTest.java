package de.spraener.prjxp.lpgdscript;

import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 07 hardening tests: CRLF + tab indentation, comment/string masking, multi-line
 * signatures, lambdas, deduped unresolved-reference warnings, and a performance sanity check.
 * Fixtures live in {@code fixtures/hardening/}.
 */
class GdscriptHardeningTest {

    private final GdscriptStructureScanner scanner = new GdscriptStructureScanner();

    private File fixture(String name) {
        return Paths.get("src", "test", "resources", "fixtures", name).toFile();
    }

    private static List<String> spans(List<GdscriptFileModel.Section> sections) {
        return sections.stream().map(s -> s.fromLine() + "-" + s.toLine()).toList();
    }

    private static List<String> ids(CodeGraph g) {
        return g.nodes().stream().map(GraphNode::id).sorted().toList();
    }

    private static List<GraphEdge> edgesOf(CodeGraph g, EdgeType type) {
        return g.edges().stream().filter(e -> e.type() == type).toList();
    }

    private static boolean hasEdge(CodeGraph g, String source, String target, EdgeType type) {
        return g.edges().stream().anyMatch(e -> e.type() == type
                && e.source().equals(source) && e.target().equals(target));
    }

    // ------------------------------------------------------------------
    // CRLF
    // ------------------------------------------------------------------

    @Test
    void crlfScansIdenticallyToLfTwin() throws Exception {
        String lfText = Files.readString(fixture("hardening/crlf_lf.gd").toPath(), StandardCharsets.UTF_8);
        String crlfText = Files.readString(fixture("hardening/crlf.gd").toPath(), StandardCharsets.UTF_8);
        // git's autocrlf=input stores the fixture as LF; if a checkout lost the CRLF endings,
        // rebuild them in-test from the LF twin so the test is checkout-independent.
        if (!crlfText.contains("\r\n")) {
            crlfText = lfText.replace("\n", "\r\n");
        }
        assertThat(crlfText).as("the CRLF variant must use CRLF line endings").contains("\r\n");

        GdscriptFileModel crlf = scanner.scan(crlfText, "crlf.gd");
        GdscriptFileModel lf = scanner.scan(lfText, "crlf_lf.gd");

        assertThat(crlf.lines).isEqualTo(lf.lines);
        assertThat(crlf.className).isEqualTo(lf.className);
        assertThat(crlf.extendsRaw).isEqualTo(lf.extendsRaw);
        assertThat(crlf.funcs).isEqualTo(lf.funcs);
        assertThat(crlf.fields).isEqualTo(lf.fields);
        assertThat(crlf.signals).isEqualTo(lf.signals);
        assertThat(crlf.sections).isEqualTo(lf.sections);
        // and the structure is what we expect
        assertThat(crlf.className).isEqualTo("Crlf");
        assertThat(crlf.funcs).extracting(GdscriptFileModel.Func::name).containsExactly("go");
        assertThat(crlf.fields).extracting(GdscriptFileModel.Field::name).containsExactly("x");
    }

    // ------------------------------------------------------------------
    // Tabs
    // ------------------------------------------------------------------

    @Test
    void tabIndentedBodyScansLikeSpaceTwin() {
        GdscriptFileModel tabs = scanner.scan(fixture("hardening/tabs.gd"));
        GdscriptFileModel spaces = scanner.scan(fixture("hardening/tabs_spaces.gd"));

        assertThat(tabs.className).isEqualTo("Tabby");
        assertThat(tabs.funcs).hasSize(1);
        assertThat(tabs.funcs.get(0).name()).isEqualTo("go");
        // the tab-indented body yields the same statement spans + sections as the space twin
        assertThat(tabs.funcs.get(0).fromLine()).isEqualTo(spaces.funcs.get(0).fromLine());
        assertThat(tabs.funcs.get(0).toLine()).isEqualTo(spaces.funcs.get(0).toLine());
        assertThat(tabs.fields).extracting(GdscriptFileModel.Field::name)
                .isEqualTo(spaces.fields.stream().map(GdscriptFileModel.Field::name).toList());
        assertThat(spans(tabs.sections)).isEqualTo(spans(spaces.sections));
        assertThat(spans(tabs.sections)).containsExactly("0-3", "3-5", "5-7");
    }

    // ------------------------------------------------------------------
    // Comment / string masking
    // ------------------------------------------------------------------

    @Test
    void keywordsInCommentsAndStringsCreateNoStructure() {
        GdscriptFileModel m = scanner.scan(fixture("hardening/masked.gd"));
        assertThat(m.className).isEqualTo("Masked");
        // no ghost func from `# func ghost():` or `var s = "func fake():"`
        assertThat(m.funcs).extracting(GdscriptFileModel.Func::name).containsExactly("real");
        assertThat(m.fields).extracting(GdscriptFileModel.Field::name).containsExactly("s", "t");
        assertThat(m.signals).isEmpty();
    }

    @Test
    void callInsideStringLiteralYieldsNoCallEdge() {
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        b.beginRun(null);
        b.process(fixture("hardening/masked.gd"));
        CodeGraph g = b.build();

        assertThat(ids(g)).containsExactly("Masked", "Masked.real()");
        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    // ------------------------------------------------------------------
    // Multi-line signature
    // ------------------------------------------------------------------

    @Test
    void multiLineSignatureYieldsOneFuncWithCorrectParamsAndReturn() {
        GdscriptFileModel m = scanner.scan(fixture("hardening/multiline.gd"));
        assertThat(m.className).isEqualTo("Multi");
        assertThat(m.funcs).hasSize(1);
        GdscriptFileModel.Func f = m.funcs.get(0);
        assertThat(f.name()).isEqualTo("do_thing");
        assertThat(f.signatureText()).isEqualTo("func do_thing(\n\ta: int,\n\tb: String = \"x\") -> int:");
        assertThat(GdscriptMemberIds.paramText(f.signatureText())).isEqualTo("a: int, b: String = \"x\"");
        assertThat(GdscriptCodeGraphBuilder.returnType(f.signatureText())).isEqualTo("int");
    }

    // ------------------------------------------------------------------
    // Lambdas
    // ------------------------------------------------------------------

    @Test
    void lambdaCreatesNoNodeAndInnerCallCountsToEnclosingFunc(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\nfunc tick():\n\tpass\n");
        Files.writeString(root.resolve("player.gd"),
                "class_name Player\nfunc attack():\n\tvar f = func(x: Enemy): x.tick()\n");
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        b.beginRun(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // no node for the inline lambda; only the declared type + func
        assertThat(ids(g)).containsExactly("Enemy", "Enemy.tick()", "Player", "Player.attack()");
        // the call inside the lambda body is collected under the enclosing func
        assertThat(hasEdge(g, "Player.attack()", "Enemy.tick()", EdgeType.CALL)).isTrue();
    }

    // ------------------------------------------------------------------
    // Unresolved-reference warnings
    // ------------------------------------------------------------------

    @Test
    void unresolvedInProjectMethodWarnsButEngineTypeDoesNot(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\nfunc hurt(amount):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"),
                "class_name Player\n"
                + "func attack():\n"
                + "\tvar e: Enemy = Enemy.new()\n"
                + "\te.missing()\n"
                + "\te.missing()\n"
                + "\tvar v: Vector2 = Vector2.ZERO\n"
                + "\tv.length()\n");
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        b.beginRun(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());

        Logger log = Logger.getLogger(GdscriptCodeGraphBuilder.class.getName());
        List<LogRecord> records = new ArrayList<>();
        Handler h = new Handler() {
            @Override public void publish(LogRecord r) { records.add(r); }
            @Override public void flush() {}
            @Override public void close() {}
        };
        Level old = log.getLevel();
        log.setLevel(Level.ALL);
        log.addHandler(h);
        try {
            CodeGraph g = b.build();
            // no edge for the unresolved in-project method or the engine method
            assertThat(edgesOf(g, EdgeType.CALL)).noneMatch(e ->
                    e.target().contains("missing") || e.target().contains("length"));
            // the constructor still resolves
            assertThat(hasEdge(g, "Player.attack()", "Enemy", EdgeType.CALL)).isTrue();

            List<String> warnings = records.stream()
                    .filter(r -> r.getLevel() == Level.WARNING)
                    .map(LogRecord::getMessage)
                    .toList();
            // a warning for the in-project miss, deduped (two calls -> one)
            assertThat(warnings).filteredOn(m -> m.contains("missing")).hasSize(1);
            // no warning for the Engine type
            assertThat(warnings).noneMatch(m -> m.contains("length"));
        } finally {
            log.removeHandler(h);
            log.setLevel(old);
        }
    }

    // ------------------------------------------------------------------
    // Performance
    // ------------------------------------------------------------------

    @Test
    void twoHundredFileProjectBuildsInUnderThirtySeconds(@TempDir Path root) throws Exception {
        for (int i = 0; i < 200; i++) {
            Files.writeString(root.resolve("file" + i + ".gd"),
                    "class_name C" + i + "\n"
                    + "extends Node\n"
                    + "var x = " + i + "\n"
                    + "func go(a):\n\tpass\n"
                    + "func other():\n\tpass\n");
        }
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        long start = System.nanoTime();
        b.beginRun(root);
        for (int i = 0; i < 200; i++) {
            b.process(root.resolve("file" + i + ".gd").toFile());
        }
        CodeGraph g = b.build();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(g.nodes()).isNotEmpty();
        assertThat(elapsedMs).as("200-file build took %d ms", elapsedMs).isLessThan(30_000);
    }
}
