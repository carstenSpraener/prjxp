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
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Tests for {@link GdscriptCodeGraphBuilder}: the host-driven two-pass lifecycle
 * ({@code beginRun} / {@code process} / {@code build}), node emission with ids
 * byte-identical to the chunker's, the Phase 04 structural edges
 * (CONTAINS / EXTENDS / IMPORT / FIELD / PARAM / RETURN) and the Phase 05 CALL edges
 * (4-stage, precision-first resolution).
 */
class GdscriptCodeGraphBuilderTest {

    private static final Path FIXTURES = Paths.get("src", "test", "resources", "fixtures", "graph");

    private static GdscriptCodeGraphBuilder builderFor(Path root) {
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        b.beginRun(root);
        return b;
    }

    private static File fixture(String name) {
        return FIXTURES.resolve(name).toFile();
    }

    private static List<File> gdFiles() {
        return List.of(fixture("player.gd"), fixture("enemy.gd"), fixture("no_name.gd"), fixture("game_manager.gd"));
    }

    private static List<String> ids(CodeGraph g) {
        return g.nodes().stream().map(GraphNode::id).sorted().toList();
    }

    private static List<String> idFilePairs(CodeGraph g) {
        return g.nodes().stream().map(n -> n.id() + "|" + n.file()).sorted().toList();
    }

    // ------------------------------------------------------------------
    // matches
    // ------------------------------------------------------------------

    @Test
    void matchesOnlyGdFiles() {
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        assertThat(b.matches(new File("player.gd"))).isTrue();
        assertThat(b.matches(new File("player.cs"))).isFalse();
        assertThat(b.matches(new File("player.gd.txt"))).isFalse();
        assertThat(b.matches(new File("player.GD"))).isFalse();
    }

    // ------------------------------------------------------------------
    // Node emission
    // ------------------------------------------------------------------

    @Test
    void singleFileWithClassNameEmitsTypeAndMethodNodes(@TempDir Path root) throws Exception {
        Path f = root.resolve("player.gd");
        Files.writeString(f, "class_name Player\nextends CharacterBody2D\n\n"
                + "func move(dir):\n\tpass\n\nfunc _ready():\n\tpass\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(f.toFile());
        CodeGraph g = b.build();

        Map<String, GraphNode> byId = g.nodeById();
        assertThat(byId).containsOnlyKeys("Player", "Player.move(dir)", "Player._ready()");
        assertThat(byId.get("Player").isMethod()).isFalse();
        assertThat(byId.get("Player.move(dir)").isMethod()).isTrue();
        assertThat(byId.get("Player._ready()").isMethod()).isTrue();
        for (GraphNode n : g.nodes()) {
            assertThat(n.language()).isEqualTo("gdscript");
            assertThat(n.clusterId()).as("unrated node %s", n.id()).isNull();
            assertThat(n.weight()).as("unrated node %s", n.id()).isEqualTo(0.0);
            assertThat(n.file()).isEqualTo("player.gd");
        }
    }

    @Test
    void fileWithoutClassNameUsesProjectRelativePath(@TempDir Path root) throws Exception {
        Path src = root.resolve("src");
        Files.createDirectories(src);
        Path f = src.resolve("no_name.gd");
        Files.copy(FIXTURES.resolve("no_name.gd"), f);
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(f.toFile());
        CodeGraph g = b.build();

        assertThat(ids(g)).containsExactly("src/no_name.gd", "src/no_name.gd.tick()");
        assertThat(g.nodeById().get("src/no_name.gd").isMethod()).isFalse();
        assertThat(g.nodeById().get("src/no_name.gd").file()).isEqualTo("src/no_name.gd");
        assertThat(g.nodeById().get("src/no_name.gd.tick()").isMethod()).isTrue();
        assertThat(g.nodeById().get("src/no_name.gd.tick()").file()).isEqualTo("src/no_name.gd");
    }

    @Test
    void innerClassGetsQualifiedTypeAndMethodNodes() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("player.gd"));
        CodeGraph g = b.build();

        Map<String, GraphNode> byId = g.nodeById();
        assertThat(byId).containsKeys("Player", "Player.AI", "Player.AI.think()");
        assertThat(byId.get("Player.AI").isMethod()).isFalse();
        assertThat(byId.get("Player.AI").file()).isEqualTo("player.gd");
        assertThat(byId.get("Player.AI.think()").isMethod()).isTrue();
        assertThat(byId.get("Player.AI.think()").file()).isEqualTo("player.gd");
    }

    @Test
    void wholeDirectoryYieldsExpectedUnratedNodes() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        for (File f : gdFiles()) {
            b.process(f);
        }
        CodeGraph g = b.build();

        assertThat(ids(g)).containsExactly(
                "Enemy", "Enemy._init()", "Enemy.hurt(amount)",
                "GameManager", "GameManager.startGame()",
                "Player", "Player.AI", "Player.AI.think()", "Player._ready()",
                "Player.attack()", "Player.bump()", "Player.move(dir)", "Player.reset()",
                "no_name.gd", "no_name.gd.tick()");
        assertThat(g.nodes()).hasSize(15);
        assertThat(g.nodeById()).hasSize(15);
        // Phase 04: every func gets a CONTAINS edge. Phase 05: the fixture call bodies resolve to
        // CALL edges (super.move -> Engine base: no edge; u.hurt -> untyped receiver: no edge).
        assertThat(g.edges()).containsExactly(
                new GraphEdge("Player", "Player.move(dir)", EdgeType.CONTAINS, false),
                new GraphEdge("Player", "Player.reset()", EdgeType.CONTAINS, false),
                new GraphEdge("Player", "Player.bump()", EdgeType.CONTAINS, false),
                new GraphEdge("Player", "Player.attack()", EdgeType.CONTAINS, false),
                new GraphEdge("Player", "Player._ready()", EdgeType.CONTAINS, false),
                new GraphEdge("Player.AI", "Player.AI.think()", EdgeType.CONTAINS, false),
                new GraphEdge("Enemy", "Enemy._init()", EdgeType.CONTAINS, false),
                new GraphEdge("Enemy", "Enemy.hurt(amount)", EdgeType.CONTAINS, false),
                new GraphEdge("no_name.gd", "no_name.gd.tick()", EdgeType.CONTAINS, false),
                new GraphEdge("GameManager", "GameManager.startGame()", EdgeType.CONTAINS, false),
                new GraphEdge("Player.move(dir)", "Player.reset()", EdgeType.CALL, false),
                new GraphEdge("Player.move(dir)", "Player.bump()", EdgeType.CALL, false),
                new GraphEdge("Player.attack()", "Enemy._init()", EdgeType.CALL, false),
                new GraphEdge("Player.attack()", "Enemy.hurt(amount)", EdgeType.CALL, false),
                new GraphEdge("Player._ready()", "GameManager.startGame()", EdgeType.CALL, false));
        for (GraphNode n : g.nodes()) {
            assertThat(n.language()).isEqualTo("gdscript");
            assertThat(n.clusterId()).isNull();
            assertThat(n.weight()).isEqualTo(0.0);
        }
    }

    @Test
    void multiParamAndParenslessFuncIds(@TempDir Path root) throws Exception {
        Path f = root.resolve("t.gd");
        Files.writeString(f, "class_name T\n"
                + "var hp: int = 5\n"
                + "func f(a: Array = [1, 2], b: Dictionary = {}):\n\tpass\n"
                + "func g\n\tpass\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(f.toFile());
        assertThat(ids(b.build())).containsExactly(
                "T", "T.f(a: Array = [1, 2], b: Dictionary = {})", "T.g()");
    }

    @Test
    void blankClassNameFallsBackToFileName(@TempDir Path root) throws Exception {
        Path f = root.resolve("blank.gd");
        Files.writeString(f, "class_name \n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(f.toFile());
        assertThat(ids(b.build())).containsExactly("blank.gd");
    }

    // ------------------------------------------------------------------
    // Determinism / lifecycle
    // ------------------------------------------------------------------

    @Test
    void processingOrderDoesNotAffectNodeSet() {
        List<File> files = gdFiles();
        GdscriptCodeGraphBuilder b1 = builderFor(FIXTURES);
        files.forEach(b1::process);

        GdscriptCodeGraphBuilder b2 = builderFor(FIXTURES);
        List<File> reversed = new ArrayList<>(files);
        Collections.reverse(reversed);
        reversed.forEach(b2::process);

        assertThat(idFilePairs(b2.build())).isEqualTo(idFilePairs(b1.build()));
    }

    @Test
    void beginRunClearsPreviousRunState(@TempDir Path root) throws Exception {
        Path f = root.resolve("a.gd");
        Files.writeString(f, "class_name A\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(f.toFile());
        assertThat(b.build().nodes()).isNotEmpty();

        b.beginRun(root);
        CodeGraph g = b.build();
        assertThat(g.nodes()).isEmpty();
        assertThat(g.edges()).isEmpty();
        assertThat(b.autoloads()).isEmpty();
    }

    @Test
    void buildDedupesRepeatedFiles() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("player.gd"));
        b.process(fixture("player.gd"));
        CodeGraph g = b.build();
        assertThat(g.nodes()).hasSize(8);
        assertThat(g.nodeById()).hasSize(8);
    }

    @Test
    void nullRootFallsBackToAbsolutePath() {
        GdscriptCodeGraphBuilder b = new GdscriptCodeGraphBuilder();
        b.beginRun(null);
        File f = fixture("enemy.gd");
        b.process(f);
        GraphNode n = b.build().nodeById().get("Enemy");
        assertThat(n).isNotNull();
        String expected = f.toPath().toAbsolutePath().normalize().toString().replace(File.separatorChar, '/');
        assertThat(n.file()).isEqualTo(expected);
    }

    // ------------------------------------------------------------------
    // project.godot autoloads
    // ------------------------------------------------------------------

    @Test
    void autoloadsAreReadFromProjectGodot() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        assertThat(b.autoloads()).containsExactlyEntriesOf(Map.of("GameManager", "res://game_manager.gd"));
    }

    @Test
    void missingProjectGodotYieldsEmptyAutoloads(@TempDir Path root) {
        GdscriptCodeGraphBuilder b = builderFor(root);
        assertThat(b.autoloads()).isEmpty();
    }

    @Test
    void autoloadParsingSkipsCommentsOtherSectionsAndEmptyValues(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("project.godot"),
                "; a comment\n"
                + "[application]\n"
                + "config/name=MyGame\n"
                + "[autoload]\n"
                + "# another comment\n"
                + "; semicolon comment\n"
                + "Audio=\"*res://audio.gd\"\n"
                + "InputMap=\"res://input.gd\"\n"
                + "\n"
                + "NoEquals\n"
                + "Empty=\n"
                + "=orphan\n"
                + "[rendering]\n"
                + "driver=gles3\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        assertThat(b.autoloads()).containsExactlyInAnyOrderEntriesOf(
                Map.of("Audio", "res://audio.gd", "InputMap", "res://input.gd"));
    }

    @Test
    void unreadableProjectGodotNeverFails(@TempDir Path root) throws Exception {
        byte[] good = "[autoload]\nBad=\"*res://x.gd\"\n".getBytes(StandardCharsets.UTF_8);
        byte[] bytes = new byte[good.length + 1];
        System.arraycopy(good, 0, bytes, 0, good.length);
        bytes[good.length] = (byte) 0xFF; // invalid UTF-8 -> readAllLines throws
        Files.write(root.resolve("project.godot"), bytes);

        assertThatCode(() -> builderFor(root)).doesNotThrowAnyException();
        assertThat(builderFor(root).autoloads()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Robustness
    // ------------------------------------------------------------------

    @Test
    void badFileDoesNotAbortRun(@TempDir Path root) throws Exception {
        Files.createDirectories(root.resolve("bad.gd")); // a directory named .gd: the scanner's read fails
        GdscriptCodeGraphBuilder b = builderFor(root);
        assertThatCode(() -> b.process(root.resolve("bad.gd").toFile())).doesNotThrowAnyException();
        assertThatCode(() -> b.process(root.resolve("missing.gd").toFile())).doesNotThrowAnyException();

        // the run continues: a valid file processed afterwards is still registered
        Path good = root.resolve("good.gd");
        Files.writeString(good, "class_name Good\nfunc ok():\n\tpass\n");
        b.process(good.toFile());
        assertThat(b.build().nodeById()).containsKeys("Good", "Good.ok()");
    }

    // ------------------------------------------------------------------
    // Structural edges (Phase 04)
    // ------------------------------------------------------------------

    private static boolean hasEdge(CodeGraph g, String source, String target, EdgeType type) {
        return g.edges().stream().anyMatch(e -> e.type() == type
                && e.source().equals(source) && e.target().equals(target));
    }

    private static List<GraphEdge> edgesOf(CodeGraph g, EdgeType type) {
        return g.edges().stream().filter(e -> e.type() == type).toList();
    }

    @Test
    void containsEdgesLinkTypeToItsMethods() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("player.gd"));
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player", "Player.move(dir)", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "Player", "Player._ready()", EdgeType.CONTAINS)).isTrue();
        assertThat(hasEdge(g, "Player.AI", "Player.AI.think()", EdgeType.CONTAINS)).isTrue();
        assertThat(edgesOf(g, EdgeType.CONTAINS)).hasSize(6);
    }

    @Test
    void extendsBareInProjectTypeResolves(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("player.gd"), "class_name Player\nextends CharacterBody2D\n");
        Files.writeString(root.resolve("enemy2.gd"), "class_name Enemy2\nextends Player\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("player.gd").toFile());
        b.process(root.resolve("enemy2.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Enemy2", "Player", EdgeType.EXTENDS)).isTrue();
        assertThat(edgesOf(g, EdgeType.EXTENDS)).hasSize(1);
    }

    @Test
    void extendsEngineTypeYieldsNoEdge() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("player.gd")); // extends CharacterBody2D
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.EXTENDS)).isEmpty();
    }

    @Test
    void extendsPathFormResolvesToDeclaredType() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("player.gd"));
        b.process(fixture("boss.gd")); // extends "res://player.gd"
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Boss", "Player", EdgeType.EXTENDS)).isTrue();
    }

    @Test
    void importPreloadAndLoadEmitImportEdges(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\nextends Node2D\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "preload(\"res://enemy.gd\") as E\n"
                + "load(\"res://enemy.gd\")\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // preload + load of the same path dedupe to a single IMPORT edge
        assertThat(edgesOf(g, EdgeType.IMPORT)).containsExactly(
                new GraphEdge("Player", "Enemy", EdgeType.IMPORT, false));
    }

    @Test
    void importOfNonGdResourceYieldsNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("scene.gd"), "class_name Scene\npreload(\"res://x.tres\")\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("scene.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.IMPORT)).isEmpty();
    }

    @Test
    void relativeImportPathResolvesAgainstFileDir(@TempDir Path root) throws Exception {
        Path sub = root.resolve("sub");
        Files.createDirectories(sub);
        Files.writeString(sub.resolve("a.gd"), "class_name A\n");
        Files.writeString(sub.resolve("b.gd"), "class_name B\npreload(\"a.gd\")\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(sub.resolve("a.gd").toFile());
        b.process(sub.resolve("b.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "B", "A", EdgeType.IMPORT)).isTrue();
    }

    @Test
    void fieldTypeAnnotationsResolveInProjectTypesOnly() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("enemy.gd"));
        b.process(fixture("boss.gd")); // var guard: Enemy / var pos: Vector2
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.FIELD)).containsExactly(
                new GraphEdge("Boss", "Enemy", EdgeType.FIELD, false));
    }

    @Test
    void typedArrayFieldResolvesElementType(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n");
        Files.writeString(root.resolve("army.gd"), "class_name Army\nvar units: Array[Enemy]\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("army.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Army", "Enemy", EdgeType.FIELD)).isTrue();
    }

    @Test
    void paramTypeAnnotationsResolveInProjectTypesOnly(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func hit(e: Enemy):\n\tpass\n"
                + "func bump(e):\n\tpass\n"); // untyped param -> no edge
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.PARAM)).containsExactly(
                new GraphEdge("Player.hit(e: Enemy)", "Enemy", EdgeType.PARAM, false));
    }

    @Test
    void paramWithDefaultValueStillResolvesType(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func hit(e: Enemy = null):\n\tpass\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player.hit(e: Enemy = null)", "Enemy", EdgeType.PARAM)).isTrue();
    }

    @Test
    void returnTypeAnnotationsResolveInProjectTypesOnly(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func make() -> Enemy:\n\tpass\n"
                + "func other() -> Vector2:\n\tpass\n"); // Engine type -> no edge
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.RETURN)).containsExactly(
                new GraphEdge("Player.make()", "Enemy", EdgeType.RETURN, false));
    }

    @Test
    void noImplementsNoAnnotationEdges() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        for (File f : gdFiles()) {
            b.process(f);
        }
        b.process(fixture("boss.gd"));
        CodeGraph g = b.build();

        assertThat(g.edges()).noneMatch(e -> e.type() == EdgeType.IMPLEMENTS
                || e.type() == EdgeType.ANNOTATION);
    }

    @Test
    void identicalReferencesDedupeToSingleEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n");
        Files.writeString(root.resolve("dup.gd"), "class_name Dup\n"
                + "var a: Enemy\nvar b: Enemy\n"
                + "preload(\"res://enemy.gd\") as E1\npreload(\"res://enemy.gd\") as E2\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("dup.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.FIELD)).hasSize(1);
        assertThat(edgesOf(g, EdgeType.IMPORT)).hasSize(1);
    }

    @Test
    void ambiguousSimpleNameYieldsNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("x.gd"), "class_name X\nclass Dup:\n\tvar a = 1\n");
        Files.writeString(root.resolve("y.gd"), "class_name Y\nclass Dup:\n\tvar b = 2\n");
        Files.writeString(root.resolve("z.gd"), "class_name Z\nvar d: Dup\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("x.gd").toFile());
        b.process(root.resolve("y.gd").toFile());
        b.process(root.resolve("z.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.FIELD)).isEmpty();
    }

    @Test
    void bossFixtureYieldsExpectedEdgeSet() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        b.process(fixture("player.gd"));
        b.process(fixture("enemy.gd"));
        b.process(fixture("boss.gd"));
        CodeGraph g = b.build();

        List<String> sorted = g.edges().stream()
                .map(e -> e.source() + " " + e.type() + " " + e.target())
                .sorted()
                .toList();
        // game_manager.gd is not processed here, so the GameManager autoload call in _ready
        // has no declared target and yields no edge.
        assertThat(sorted).containsExactly(
                "Boss CONTAINS Boss.spawn(g: Enemy)",
                "Boss EXTENDS Player",
                "Boss FIELD Enemy",
                "Boss IMPORT Enemy",
                "Boss.spawn(g: Enemy) PARAM Enemy",
                "Boss.spawn(g: Enemy) RETURN Enemy",
                "Enemy CONTAINS Enemy._init()",
                "Enemy CONTAINS Enemy.hurt(amount)",
                "Player CONTAINS Player._ready()",
                "Player CONTAINS Player.attack()",
                "Player CONTAINS Player.bump()",
                "Player CONTAINS Player.move(dir)",
                "Player CONTAINS Player.reset()",
                "Player.AI CONTAINS Player.AI.think()",
                "Player.attack() CALL Enemy._init()",
                "Player.attack() CALL Enemy.hurt(amount)",
                "Player.move(dir) CALL Player.bump()",
                "Player.move(dir) CALL Player.reset()");
    }

    // ------------------------------------------------------------------
    // CALL edges (Phase 05)
    // ------------------------------------------------------------------

    @Test
    void fixtureCallBodiesResolveToExpectedCallEdges() {
        GdscriptCodeGraphBuilder b = builderFor(FIXTURES);
        for (File f : gdFiles()) {
            b.process(f);
        }
        CodeGraph g = b.build();

        // super.move -> Engine base: no edge; u.hurt -> untyped receiver: no edge
        assertThat(edgesOf(g, EdgeType.CALL)).containsExactly(
                new GraphEdge("Player.move(dir)", "Player.reset()", EdgeType.CALL, false),
                new GraphEdge("Player.move(dir)", "Player.bump()", EdgeType.CALL, false),
                new GraphEdge("Player.attack()", "Enemy._init()", EdgeType.CALL, false),
                new GraphEdge("Player.attack()", "Enemy.hurt(amount)", EdgeType.CALL, false),
                new GraphEdge("Player._ready()", "GameManager.startGame()", EdgeType.CALL, false));
    }

    @Test
    void unqualifiedCallResolvesToOwnClassMethod(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func move(dir):\n\treset()\n"
                + "func reset():\n\tpass\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player.move(dir)", "Player.reset()", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void selfAndSuperCallsResolve(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("base.gd"), "class_name Base\n"
                + "func move(dir):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\nextends Base\n"
                + "func move(dir):\n\tself.take_damage(5)\n\tsuper.move(dir)\n"
                + "func take_damage(amount):\n\tpass\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("base.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player.move(dir)", "Player.take_damage(amount)", EdgeType.CALL)).isTrue();
        assertThat(hasEdge(g, "Player.move(dir)", "Base.move(dir)", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(2);
    }

    @Test
    void superCallToEngineBaseYieldsNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("player.gd"), "class_name Player\nextends CharacterBody2D\n"
                + "func move(dir):\n\tsuper.move(dir)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void typedReceiverCallResolvesToDeclaredType(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n"
                + "func hurt(amount):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func attack():\n\tvar e: Enemy = Enemy.new()\n\te.hurt(5)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player.attack()", "Enemy.hurt(amount)", EdgeType.CALL)).isTrue();
        // Enemy declares no _init: the constructor call targets the type node
        assertThat(hasEdge(g, "Player.attack()", "Enemy", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(2);
    }

    @Test
    void untypedReceiverYieldsNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n"
                + "func hurt(amount):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func attack():\n\tvar e = null\n\te.hurt(5)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void constructorCallTargetsMatchingInit(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n"
                + "func _init():\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func attack():\n\tvar e = Enemy.new()\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player.attack()", "Enemy._init()", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void constructorArityMismatchFallsBackToTypeNode(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n"
                + "func _init(x):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func attack():\n\tvar e = Enemy.new()\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // _init(x) has arity 1, the call has arity 0 -> no _init match -> the type node
        assertThat(hasEdge(g, "Player.attack()", "Enemy", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void preloadConstructorResolvesToPreloadedType(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n"
                + "func _init():\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func attack():\n\tvar u = preload(\"res://enemy.gd\").new()\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player.attack()", "Enemy._init()", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void autoloadCallResolvesViaProjectGodot(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("project.godot"), "[autoload]\nGameManager=\"*res://game_manager.gd\"\n");
        Files.writeString(root.resolve("game_manager.gd"), "class_name GameManager\n"
                + "func startGame():\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func _ready():\n\tGameManager.startGame()\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("game_manager.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(hasEdge(g, "Player._ready()", "GameManager.startGame()", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void disabledAutoloadYieldsNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("project.godot"), "[autoload]\nSaveSystem=\"res://save_system.gd\"\n");
        Files.writeString(root.resolve("save_system.gd"), "class_name SaveSystem\n"
                + "func save():\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func _ready():\n\tSaveSystem.save()\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("save_system.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // a disabled (no '*') autoload is not a global identifier
        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void autoloadOfUnprocessedFileYieldsNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("project.godot"), "[autoload]\nGameManager=\"*res://game_manager.gd\"\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func _ready():\n\tGameManager.startGame()\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("player.gd").toFile()); // game_manager.gd is never processed
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void dynamicConstructsYieldNoEdge(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func _ready():\n"
                + "\tget_node(\"X\").foo()\n"
                + "\tvar c = Callable(self, \"foo\")\n"
                + "\t$Sprite2D.show()\n"
                + "\tsomeEngine.method()\n"
                + "\ta.b.c()\n"
                + "func foo():\n\tpass\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void ambiguousReceiverTypeYieldsNoEdge(@TempDir Path root) throws Exception {
        // two in-project types with the same simple name (inner classes of different outers)
        Files.writeString(root.resolve("x.gd"), "class_name X\nclass Dup:\n\tfunc foo(x):\n\t\tpass\n");
        Files.writeString(root.resolve("y.gd"), "class_name Y\nclass Dup:\n\tfunc foo(x):\n\t\tpass\n");
        Files.writeString(root.resolve("z.gd"), "class_name Z\n"
                + "func go():\n\tvar d: Dup = Dup.new()\n\td.foo(1)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("x.gd").toFile());
        b.process(root.resolve("y.gd").toFile());
        b.process(root.resolve("z.gd").toFile());
        CodeGraph g = b.build();

        assertThat(edgesOf(g, EdgeType.CALL)).isEmpty();
    }

    @Test
    void inheritedMethodFoundThroughExtendsChain(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("base.gd"), "class_name Base\n"
                + "func heal(amount):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\nextends Base\n"
                + "func attack():\n\theal(5)\n\tvar p: Player\n\tp.heal(1)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("base.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // both calls (unqualified + typed receiver) resolve through the chain and dedupe
        assertThat(hasEdge(g, "Player.attack()", "Base.heal(amount)", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void overrideResolvesToMostDerivedDeclaration(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("base.gd"), "class_name Base\n"
                + "func move(dir):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\nextends Base\n"
                + "func move(dir):\n\tpass\n"
                + "func go():\n\tmove(1)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("base.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // an override is not ambiguous: the most-derived declaration in the chain wins
        assertThat(hasEdge(g, "Player.go()", "Player.move(dir)", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(1);
    }

    @Test
    void lambdaCallsBelongToEnclosingFunc(@TempDir Path root) throws Exception {
        Files.writeString(root.resolve("enemy.gd"), "class_name Enemy\n"
                + "func hurt(amount):\n\tpass\n");
        Files.writeString(root.resolve("player.gd"), "class_name Player\n"
                + "func attack():\n"
                + "\tvar f = func(e): e.hurt(5)\n"
                + "\tvar e: Enemy = Enemy.new()\n"
                + "\te.hurt(1)\n");
        GdscriptCodeGraphBuilder b = builderFor(root);
        b.process(root.resolve("enemy.gd").toFile());
        b.process(root.resolve("player.gd").toFile());
        CodeGraph g = b.build();

        // the lambda's e is not a local of attack(); only the typed e below resolves
        assertThat(hasEdge(g, "Player.attack()", "Enemy.hurt(amount)", EdgeType.CALL)).isTrue();
        assertThat(hasEdge(g, "Player.attack()", "Enemy", EdgeType.CALL)).isTrue();
        assertThat(edgesOf(g, EdgeType.CALL)).hasSize(2);
    }
}
