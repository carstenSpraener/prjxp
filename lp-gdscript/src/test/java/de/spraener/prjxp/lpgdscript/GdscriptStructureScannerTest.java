package de.spraener.prjxp.lpgdscript;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link GdscriptStructureScanner}: the shared scan of a {@code .gd} file into a
 * {@link GdscriptFileModel}. Line numbers are 0-based; spans are {@code [fromLine, toLine)}.
 */
class GdscriptStructureScannerTest {

    private final GdscriptStructureScanner scanner = new GdscriptStructureScanner();

    private File fixture(String name) {
        return Paths.get("src", "test", "resources", "fixtures", name).toFile();
    }

    private GdscriptFileModel scanFixture(String name) {
        File f = fixture(name);
        assertThat(f).as("fixture %s", name).exists();
        return scanner.scan(f);
    }

    /** Section spans as {@code "from-to"} strings, in tiling order. */
    private static List<String> spans(List<GdscriptFileModel.Section> sections) {
        return sections.stream().map(s -> s.fromLine() + "-" + s.toLine()).toList();
    }

    // ------------------------------------------------------------------
    // Player.gd
    // ------------------------------------------------------------------

    @Test
    void playerClassAndExtends() {
        GdscriptFileModel m = scanFixture("Player.gd");
        assertThat(m.className).isEqualTo("Player");
        assertThat(m.fileBaseName).isEqualTo("Player.gd");
        assertThat(m.extendsRaw).isEqualTo("CharacterBody2D");
        assertThat(m.lines).hasSize(17);
    }

    @Test
    void playerFuncs() {
        GdscriptFileModel m = scanFixture("Player.gd");
        assertThat(m.funcs).hasSize(2);
        assertThat(m.funcs.get(0).name()).isEqualTo("move");
        assertThat(m.funcs.get(0).signatureText()).isEqualTo("func move(dir):");
        assertThat(m.funcs.get(0).fromLine()).isEqualTo(9);
        assertThat(m.funcs.get(0).toLine()).isEqualTo(12);
        assertThat(m.funcs.get(1).name()).isEqualTo("_ready");
        assertThat(m.funcs.get(1).signatureText()).isEqualTo("func _ready():");
        assertThat(m.funcs.get(1).fromLine()).isEqualTo(12);
        assertThat(m.funcs.get(1).toLine()).isEqualTo(15);
    }

    @Test
    void playerFieldsAndSignal() {
        GdscriptFileModel m = scanFixture("Player.gd");
        assertThat(m.fields).hasSize(2);
        assertThat(m.fields.get(0).name()).isEqualTo("speed");
        assertThat(m.fields.get(0).typeText()).isNull();
        assertThat(m.fields.get(0).rawText()).isEqualTo("@export var speed = 300");
        assertThat(m.fields.get(0).fromLine()).isEqualTo(4);
        assertThat(m.fields.get(0).toLine()).isEqualTo(5);
        assertThat(m.fields.get(1).name()).isEqualTo("health");
        assertThat(m.fields.get(1).typeText()).isNull();
        assertThat(m.fields.get(1).fromLine()).isEqualTo(5);

        assertThat(m.signals).hasSize(1);
        assertThat(m.signals.get(0).name()).isEqualTo("died");
        assertThat(m.signals.get(0).fromLine()).isEqualTo(6);
        // the trailing blank line is a block continuation, so the span covers it
        assertThat(m.signals.get(0).toLine()).isEqualTo(8);
        assertThat(m.imports).isEmpty();
    }

    @Test
    void playerInnerClass() {
        GdscriptFileModel m = scanFixture("Player.gd");
        assertThat(m.innerClasses).hasSize(1);
        GdscriptFileModel.InnerClass ai = m.innerClasses.get(0);
        assertThat(ai.name()).isEqualTo("AI");
        assertThat(ai.fromLine()).isEqualTo(15);
        assertThat(ai.toLine()).isEqualTo(17);
        assertThat(ai.body().className).isNull();
        assertThat(ai.body().lines).containsExactly("\tvar brain = 1");
        assertThat(ai.body().fields).hasSize(1);
        assertThat(ai.body().fields.get(0).name()).isEqualTo("brain");
        assertThat(ai.body().fields.get(0).fromLine()).isEqualTo(0);
        assertThat(ai.body().fields.get(0).toLine()).isEqualTo(1);
    }

    @Test
    void playerSectionsTileTheFile() {
        GdscriptFileModel m = scanFixture("Player.gd");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("header", "fields", "funcDoc", "func", "func", "header", "fields");
        assertThat(spans(m.sections)).containsExactly(
                "0-4", "4-8", "8-9", "9-12", "12-15", "15-16", "16-17");
        // lossless: contiguous coverage of the whole file
        int covered = 0;
        for (GdscriptFileModel.Section s : m.sections) {
            assertThat(s.fromLine()).as("gap before section %s", s.type()).isEqualTo(covered);
            covered = s.toLine();
        }
        assertThat(covered).isEqualTo(m.lines.length);
    }

    // ------------------------------------------------------------------
    // NoClassName.gd
    // ------------------------------------------------------------------

    @Test
    void noClassNameModel() {
        GdscriptFileModel m = scanFixture("NoClassName.gd");
        assertThat(m.className).isNull();
        assertThat(m.fileBaseName).isEqualTo("NoClassName.gd");
        assertThat(m.extendsRaw).isEqualTo("Node");
        assertThat(m.fields).extracting(GdscriptFileModel.Field::name).containsExactly("x");
        assertThat(m.fields.get(0).typeText()).isNull();
        assertThat(m.funcs).extracting(GdscriptFileModel.Func::name).containsExactly("go");
        assertThat(m.funcs.get(0).signatureText()).isEqualTo("func go():");
        assertThat(m.funcs.get(0).fromLine()).isEqualTo(2);
        assertThat(m.funcs.get(0).toLine()).isEqualTo(4);
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("header", "fields", "func");
    }

    // ------------------------------------------------------------------
    // MultiLine.gd
    // ------------------------------------------------------------------

    @Test
    void multiLineFuncSignature() {
        GdscriptFileModel m = scanFixture("MultiLine.gd");
        assertThat(m.className).isEqualTo("Widget");
        assertThat(m.extendsRaw).isEqualTo("Control");
        assertThat(m.funcs).hasSize(1);
        GdscriptFileModel.Func f = m.funcs.get(0);
        assertThat(f.name()).isEqualTo("do_thing");
        assertThat(f.signatureText()).isEqualTo("func do_thing(\n\t\ta,\n\t\tb = 2):");
        assertThat(f.fromLine()).isEqualTo(11);
        assertThat(f.toLine()).isEqualTo(15);
        assertThat(GdscriptMemberIds.paramText(f.signatureText())).isEqualTo("a, b = 2");
        assertThat(GdscriptMemberIds.funcId("Widget", f.name(), GdscriptMemberIds.paramText(f.signatureText())))
                .isEqualTo("Widget.do_thing(a, b = 2)");
    }

    @Test
    void multiLineFieldsAndSections() {
        GdscriptFileModel m = scanFixture("MultiLine.gd");
        // the enum statement yields no field; the property-accessor var does
        assertThat(m.fields).extracting(GdscriptFileModel.Field::name).containsExactly("active");
        assertThat(m.fields.get(0).typeText()).isNull();
        assertThat(m.fields.get(0).fromLine()).isEqualTo(8);
        assertThat(m.fields.get(0).toLine()).isEqualTo(11);
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("header", "fields", "func");
        assertThat(spans(m.sections)).containsExactly("0-3", "3-11", "11-15");
    }

    // ------------------------------------------------------------------
    // Degenerate inputs
    // ------------------------------------------------------------------

    @Test
    void unreadableFileYieldsEmptyModel() {
        GdscriptFileModel m = scanner.scan(Paths.get("src", "test", "resources", "fixtures", "no-such-file.gd").toFile());
        assertThat(m.className).isNull();
        assertThat(m.fileBaseName).isEqualTo("no-such-file.gd");
        assertThat(m.extendsRaw).isNull();
        assertThat(m.lines).isEmpty();
        assertThat(m.funcs).isEmpty();
        assertThat(m.fields).isEmpty();
        assertThat(m.signals).isEmpty();
        assertThat(m.imports).isEmpty();
        assertThat(m.innerClasses).isEmpty();
        assertThat(m.sections).isEmpty();
    }

    @Test
    void emptyTextYieldsEmptyModel() {
        GdscriptFileModel m = scanner.scan("", "Empty.gd");
        assertThat(m.lines).isEmpty();
        assertThat(m.sections).isEmpty();
        assertThat(m.className).isNull();
        assertThat(m.fileBaseName).isEqualTo("Empty.gd");
    }

    // ------------------------------------------------------------------
    // Synthetic scans (branch coverage of the helpers)
    // ------------------------------------------------------------------

    @Test
    void typedFieldsAndPropertyAccessors() {
        GdscriptFileModel m = scanner.scan("var hp: int = 5\nvar mp: int:\n\tset = set_mp\n", "T.gd");
        assertThat(m.fields).hasSize(2);
        assertThat(m.fields.get(0).name()).isEqualTo("hp");
        assertThat(m.fields.get(0).typeText()).isEqualTo("int");
        assertThat(m.fields.get(1).name()).isEqualTo("mp");
        assertThat(m.fields.get(1).typeText()).isEqualTo("int");
        assertThat(m.fields.get(1).fromLine()).isEqualTo(1);
        assertThat(m.fields.get(1).toLine()).isEqualTo(3);
    }

    @Test
    void constAndStaticFields() {
        GdscriptFileModel m = scanner.scan("const MAX = 10\nstatic var count = 0\n", "T.gd");
        assertThat(m.fields).extracting(GdscriptFileModel.Field::name).containsExactly("MAX", "count");
        assertThat(m.fields.get(0).typeText()).isNull();
        assertThat(m.fields.get(1).typeText()).isNull();
    }

    @Test
    void preloadAndLoadImports() {
        GdscriptFileModel m = scanner.scan("preload \"res://a.gd\" as A\nload 'res://b.tres'\n", "T.gd");
        assertThat(m.imports).hasSize(2);
        assertThat(m.imports.get(0).kind()).isEqualTo("preload");
        assertThat(m.imports.get(0).path()).isEqualTo("res://a.gd");
        assertThat(m.imports.get(0).alias()).isEqualTo("A");
        assertThat(m.imports.get(0).fromLine()).isEqualTo(0);
        assertThat(m.imports.get(1).kind()).isEqualTo("load");
        assertThat(m.imports.get(1).path()).isEqualTo("res://b.tres");
        assertThat(m.imports.get(1).alias()).isNull();
    }

    @Test
    void annotationsAndHeaderSections() {
        GdscriptFileModel m = scanner.scan("@tool\n@icon \"res://i.png\"\nextends Node\n", "T.gd");
        assertThat(m.extendsRaw).isEqualTo("Node");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type).containsExactly("header");
        assertThat(m.sections.get(0).fromLine()).isEqualTo(0);
        assertThat(m.sections.get(0).toLine()).isEqualTo(3);
    }

    @Test
    void headerAfterPreambleBecomesMisc() {
        GdscriptFileModel m = scanner.scan("var x = 1\nclass_name Foo\n", "T.gd");
        assertThat(m.className).isEqualTo("Foo");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("fields", "misc");
    }

    @Test
    void docAboveFieldMergesIntoHeaderWhilePreamble() {
        GdscriptFileModel m = scanner.scan("## doc\nvar x = 1\n", "T.gd");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("header", "fields");
        assertThat(m.sections.get(0).toLine()).isEqualTo(1);
    }

    @Test
    void docAboveFieldAfterPreambleMergesIntoFields() {
        GdscriptFileModel m = scanner.scan("var a = 1\n## doc\nvar b = 2\n", "T.gd");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type).containsExactly("fields");
        assertThat(m.sections.get(0).fromLine()).isEqualTo(0);
        assertThat(m.sections.get(0).toLine()).isEqualTo(3);
    }

    @Test
    void docAboveFuncBecomesFuncDoc() {
        GdscriptFileModel m = scanner.scan("var a = 1\n## doc\nfunc f():\n\tpass\n", "T.gd");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("fields", "funcDoc", "func");
    }

    @Test
    void docAfterPreambleNotAboveFuncOrFieldBecomesMisc() {
        GdscriptFileModel m = scanner.scan("var a = 1\n## doc\nfunc f():\n\tpass\n## trailing\n", "T.gd");
        // the trailing doc is followed by nothing -> misc
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("fields", "funcDoc", "func", "misc");
    }

    @Test
    void anonymousInnerClass() {
        GdscriptFileModel m = scanner.scan("class:\n\tvar x = 1\n", "T.gd");
        assertThat(m.innerClasses).hasSize(1);
        assertThat(m.innerClasses.get(0).name()).isEqualTo("Anonymous");
    }

    @Test
    void nestedInnerClasses() {
        GdscriptFileModel m = scanner.scan("class A:\n\tclass B:\n\t\tvar x = 1\n", "T.gd");
        assertThat(m.innerClasses).hasSize(1);
        GdscriptFileModel.InnerClass a = m.innerClasses.get(0);
        assertThat(a.name()).isEqualTo("A");
        assertThat(a.body().innerClasses).hasSize(1);
        GdscriptFileModel.InnerClass b = a.body().innerClasses.get(0);
        assertThat(b.name()).isEqualTo("B");
        assertThat(b.body().fields).extracting(GdscriptFileModel.Field::name).containsExactly("x");
        // the expanded tiling stays lossless
        assertThat(spans(m.sections)).containsExactly("0-2", "2-3");
    }

    @Test
    void innerClassWithoutPreambleGetsSyntheticHeader() {
        GdscriptFileModel m = scanner.scan("class C:\n\tvar x = 1\n", "T.gd");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type)
                .containsExactly("header", "fields");
        assertThat(m.sections.get(0).fromLine()).isEqualTo(0);
        assertThat(m.sections.get(0).toLine()).isEqualTo(1);
    }

    @Test
    void crlfAndTrailingNewlineNormalization() {
        GdscriptFileModel m = scanner.scan("class_name X\r\nvar y = 1\r\n", "T.gd");
        assertThat(m.lines).containsExactly("class_name X", "var y = 1");
        assertThat(m.className).isEqualTo("X");
    }

    @Test
    void enumStatementYieldsNoField() {
        GdscriptFileModel m = scanner.scan("enum Mode {\n\tRED,\n}\n", "T.gd");
        assertThat(m.fields).isEmpty();
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type).containsExactly("fields");
        assertThat(m.sections.get(0).toLine()).isEqualTo(3);
    }

    @Test
    void funcWithoutParens() {
        GdscriptFileModel m = scanner.scan("func foo\n\tpass\n", "T.gd");
        assertThat(m.funcs).hasSize(1);
        assertThat(m.funcs.get(0).name()).isEqualTo("foo");
        assertThat(m.funcs.get(0).signatureText()).isEqualTo("func foo\n\tpass");
        assertThat(GdscriptMemberIds.paramText(m.funcs.get(0).signatureText())).isEmpty();
    }

    @Test
    void signalWithParams() {
        GdscriptFileModel m = scanner.scan("signal died(int hp)\n", "T.gd");
        assertThat(m.signals).hasSize(1);
        assertThat(m.signals.get(0).name()).isEqualTo("died");
    }

    @Test
    void blankOnlyFile() {
        GdscriptFileModel m = scanner.scan("\n\n", "T.gd");
        assertThat(m.lines).containsExactly("", "");
        assertThat(m.sections).extracting(GdscriptFileModel.Section::type).containsExactly("misc");
    }

    @Test
    void scanFileRoundTripsThroughTempFile(@TempDir Path tempDir) throws Exception {
        File f = tempDir.resolve("P.gd").toFile();
        Files.writeString(f.toPath(), "class_name P\nvar x = 1\n", StandardCharsets.UTF_8);
        GdscriptFileModel m = scanner.scan(f);
        assertThat(m.className).isEqualTo("P");
        assertThat(m.fileBaseName).isEqualTo("P.gd");
        assertThat(m.fields).extracting(GdscriptFileModel.Field::name).containsExactly("x");
    }
}
