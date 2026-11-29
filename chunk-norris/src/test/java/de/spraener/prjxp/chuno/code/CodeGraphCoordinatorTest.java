package de.spraener.prjxp.chuno.code;

import de.spraener.prjxp.chuno.veto.VetoRegistry;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.GraphWeighter;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Plain-JUnit tests for {@link CodeGraphCoordinator} (no Spring context). The registry is the
 * real {@link LanguagePackRegistry} fed with fake packs; the veto registry is a Mockito mock;
 * the weighter is a lambda.
 */
class CodeGraphCoordinatorTest {

    @TempDir
    Path root;

    // ---------------------------------------------------------------------
    // Test doubles
    // ---------------------------------------------------------------------

    private static LanguagePack pack(String language, CodeGraphBuilder builder) {
        return new LanguagePack() {
            @Override public String language() { return language; }
            @Override public String mimeType() { return "text/x-" + language; }
            @Override public Optional<CodeGraphBuilder> codeGraph() { return Optional.of(builder); }
        };
    }

    /** A configurable fake builder that records calls and returns a canned graph. */
    static class FakeBuilder implements CodeGraphBuilder {
        private final Predicate<File> matcher;
        private final CodeGraph result;
        private final boolean throwOnProcess;
        private final boolean throwOnBuild;

        Path seenRoot;
        final List<File> processed = new ArrayList<>();

        FakeBuilder(Predicate<File> matcher, CodeGraph result) {
            this(matcher, result, false, false);
        }

        FakeBuilder(Predicate<File> matcher, CodeGraph result, boolean throwOnProcess, boolean throwOnBuild) {
            this.matcher = matcher;
            this.result = result;
            this.throwOnProcess = throwOnProcess;
            this.throwOnBuild = throwOnBuild;
        }

        @Override public boolean matches(File f) { return matcher.test(f); }
        @Override public void beginRun(Path projectRoot) { this.seenRoot = projectRoot; }
        @Override public void process(File f) {
            if (throwOnProcess) {
                throw new RuntimeException("boom in process");
            }
            processed.add(f);
        }
        @Override public CodeGraph build() {
            if (throwOnBuild) {
                throw new RuntimeException("boom in build");
            }
            return result;
        }
    }

    private VetoRegistry noVeto() {
        VetoRegistry vetos = mock(VetoRegistry.class);
        when(vetos.shouldVeto(any(Path.class), any(ProjectDefinition.class))).thenReturn(false);
        return vetos;
    }

    private ProjectDefinition pd() {
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("p");
        pd.setRootDir(root.toString());
        return pd;
    }

    private CodeGraphCoordinator coordinator(LanguagePackRegistry registry, VetoRegistry vetos, GraphWeighter weighter) {
        return new CodeGraphCoordinator(registry, vetos, weighter);
    }

    // ---------------------------------------------------------------------
    // Tests
    // ---------------------------------------------------------------------

    @Test
    void weightedGraph_beforeBeginRun_isEmpty() {
        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(), List.of()), noVeto(), g -> g);

        assertThat(c.weightedGraph()).isEmpty();
        assertThat(c.nodeById()).isEmpty();
        assertThat(c.node("anything")).isEmpty();
    }

    @Test
    void beginRun_passesRootAndProcessesMatchingFilesOnly() throws Exception {
        Files.writeString(root.resolve("A.java"), "x");
        Files.writeString(root.resolve("B.txt"), "y");

        FakeBuilder builder = new FakeBuilder(f -> f.getName().endsWith(".java"), CodeGraph.empty());
        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", builder)), List.of()),
                noVeto(), g -> g);

        c.beginRun(pd());

        assertThat(builder.seenRoot).isEqualTo(root.toAbsolutePath().normalize());
        assertThat(builder.processed).hasSize(1);
        assertThat(builder.processed.get(0).getName()).isEqualTo("A.java");
    }

    @Test
    void beginRun_skipsVetoedFiles() throws Exception {
        Path keep = root.resolve("Keep.java");
        Path veto = root.resolve("Veto.java");
        Files.writeString(keep, "x");
        Files.writeString(veto, "y");

        FakeBuilder builder = new FakeBuilder(f -> f.getName().endsWith(".java"), CodeGraph.empty());
        VetoRegistry vetos = mock(VetoRegistry.class);
        when(vetos.shouldVeto(any(Path.class), any(ProjectDefinition.class)))
                .thenAnswer(inv -> ((Path) inv.getArgument(0)).equals(veto));

        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", builder)), List.of()),
                vetos, g -> g);

        c.beginRun(pd());

        assertThat(builder.processed).containsExactly(keep.toFile());
    }

    @Test
    void beginRun_singleGraph_keepsClusterIdUnprefixed() throws Exception {
        Files.writeString(root.resolve("A.java"), "x");

        GraphNode node = GraphNode.type("demo.A", "A.java", "java");
        FakeBuilder builder = new FakeBuilder(f -> f.getName().endsWith(".java"),
                new CodeGraph(List.of(node), List.of()));

        GraphWeighter weighter = g -> new CodeGraph(
                g.nodes().stream().map(n -> n.withRating("c0", 0.5)).toList(), g.edges());

        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", builder)), List.of()),
                noVeto(), weighter);

        c.beginRun(pd());

        Optional<CodeGraph> weighted = c.weightedGraph();
        assertThat(weighted).isPresent();
        assertThat(weighted.get().nodes()).hasSize(1);
        GraphNode rated = weighted.get().nodes().get(0);
        assertThat(rated.clusterId()).isEqualTo("c0");   // single graph -> NOT prefixed
        assertThat(rated.weight()).isEqualTo(0.5);
    }

    @Test
    void beginRun_twoGraphs_prefixesClusterIds() throws Exception {
        Files.writeString(root.resolve("A.java"), "x");
        Files.writeString(root.resolve("B.cs"), "y");

        FakeBuilder javaBuilder = new FakeBuilder(f -> f.getName().endsWith(".java"),
                new CodeGraph(List.of(GraphNode.type("demo.A", "A.java", "java")), List.of()));
        FakeBuilder csBuilder = new FakeBuilder(f -> f.getName().endsWith(".cs"),
                new CodeGraph(List.of(GraphNode.type("demo.B", "B.cs", "csharp")), List.of()));

        GraphWeighter weighter = g -> new CodeGraph(
                g.nodes().stream().map(n -> n.withRating("c0", 0.5)).toList(), g.edges());

        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", javaBuilder), pack("csharp", csBuilder)), List.of()),
                noVeto(), weighter);

        c.beginRun(pd());

        CodeGraph weighted = c.weightedGraph().orElseThrow();
        assertThat(weighted.nodes()).hasSize(2);
        assertThat(weighted.nodes())
                .extracting(GraphNode::clusterId)
                .containsExactlyInAnyOrder("java:c0", "csharp:c0");
    }

    @Test
    void beginRun_mergesNodesAndEdgesAndRecomputesExternal() throws Exception {
        Files.writeString(root.resolve("A.java"), "x");
        Files.writeString(root.resolve("B.cs"), "y");

        GraphNode a = GraphNode.type("A", "A.java", "java");
        GraphEdge aToX = new GraphEdge("A", "X", EdgeType.CALL, true);
        GraphEdge aToExternal = new GraphEdge("A", "External", EdgeType.CALL, true);
        // aToX appears twice within A (duplicate) and once in B.
        FakeBuilder aBuilder = new FakeBuilder(f -> f.getName().endsWith(".java"),
                new CodeGraph(List.of(a), List.of(aToX, aToX, aToExternal)));

        GraphNode x = GraphNode.type("X", "B.cs", "csharp");
        FakeBuilder bBuilder = new FakeBuilder(f -> f.getName().endsWith(".cs"),
                new CodeGraph(List.of(x), List.of(aToX)));

        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", aBuilder), pack("csharp", bBuilder)), List.of()),
                noVeto(), g -> g);   // identity weighter

        c.beginRun(pd());

        CodeGraph weighted = c.weightedGraph().orElseThrow();
        assertThat(weighted.nodeById().keySet()).containsExactlyInAnyOrder("A", "X");

        List<GraphEdge> aToXEdges = weighted.edges().stream()
                .filter(e -> e.source().equals("A") && e.target().equals("X"))
                .toList();
        assertThat(aToXEdges).hasSize(1);                  // duplicate edge taken only once
        assertThat(aToXEdges.get(0).external()).isFalse(); // X is now a known node

        List<GraphEdge> aToExternalEdges = weighted.edges().stream()
                .filter(e -> e.source().equals("A") && e.target().equals("External"))
                .toList();
        assertThat(aToExternalEdges).hasSize(1);
        assertThat(aToExternalEdges.get(0).external()).isTrue(); // External is not a node

        assertThat(weighted.edges()).hasSize(2);
    }

    @Test
    void beginRun_brokenBuilderDoesNotBreakOtherPacks() throws Exception {
        Files.writeString(root.resolve("A.java"), "x");
        Files.writeString(root.resolve("B.cs"), "y");

        // Builder A throws in both process and build.
        FakeBuilder broken = new FakeBuilder(f -> f.getName().endsWith(".java"),
                CodeGraph.empty(), true, true);
        // Builder B delivers a graph.
        FakeBuilder good = new FakeBuilder(f -> f.getName().endsWith(".cs"),
                new CodeGraph(List.of(GraphNode.type("B", "B.cs", "csharp")), List.of()));

        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", broken), pack("csharp", good)), List.of()),
                noVeto(), g -> g);

        assertThatCode(() -> c.beginRun(pd())).doesNotThrowAnyException();

        CodeGraph weighted = c.weightedGraph().orElseThrow();
        assertThat(weighted.nodeById().keySet()).containsExactly("B");
    }

    @Test
    void beginRun_duplicateNodeId_logsAndKeepsFirst() throws Exception {
        Files.writeString(root.resolve("A.java"), "x");
        Files.writeString(root.resolve("B.cs"), "y");

        // Both graphs deliver a node with id "Same" but a different file.
        FakeBuilder aBuilder = new FakeBuilder(f -> f.getName().endsWith(".java"),
                new CodeGraph(List.of(GraphNode.type("Same", "A.java", "java")), List.of()));
        FakeBuilder bBuilder = new FakeBuilder(f -> f.getName().endsWith(".cs"),
                new CodeGraph(List.of(GraphNode.type("Same", "B.cs", "csharp")), List.of()));

        CodeGraphCoordinator c = coordinator(
                new LanguagePackRegistry(List.of(pack("java", aBuilder), pack("csharp", bBuilder)), List.of()),
                noVeto(), g -> g);

        c.beginRun(pd());

        CodeGraph weighted = c.weightedGraph().orElseThrow();
        assertThat(weighted.nodes()).hasSize(1);
        // First wins: the node from the first-merged graph (java).
        assertThat(weighted.nodes().get(0).file()).isEqualTo("A.java");
        assertThat(weighted.nodes().get(0).language()).isEqualTo("java");
    }
}
