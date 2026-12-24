package de.spraener.prjxp.mcp.tools;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.FileListResult;
import de.spraener.prjxp.common.model.FileView;
import de.spraener.prjxp.common.model.MethodView;
import de.spraener.prjxp.common.model.SearchHit;
import de.spraener.prjxp.common.model.SymbolReadResult;
import de.spraener.prjxp.common.retrieval.ContentLevel;
import de.spraener.prjxp.common.toolregistry.GroovyToolExecutor;
import de.spraener.prjxp.common.toolregistry.ToolDefinition;
import de.spraener.prjxp.common.toolregistry.ToolRegistry;
import de.spraener.prjxp.mcp.ClusterMember;
import de.spraener.prjxp.mcp.ClusterOverviewView;
import de.spraener.prjxp.mcp.ClusterSummary;
import de.spraener.prjxp.mcp.ClusterView;
import de.spraener.prjxp.mcp.GraphAggregate;
import de.spraener.prjxp.mcp.GraphNeighbor;
import de.spraener.prjxp.mcp.GraphView;
import de.spraener.prjxp.mcp.GrepResult;
import de.spraener.prjxp.mcp.PrjxpToolService;
import de.spraener.prjxp.mcp.PrjxpToolDocs;
import de.spraener.prjxp.mcp.ProjectSummary;
import de.spraener.prjxp.mcp.SemanticClusterSummary;
import de.spraener.prjxp.mcp.SemanticClusterView;
import de.spraener.prjxp.mcp.SemanticMember;
import de.spraener.prjxp.mcp.SemanticNeighbor;
import de.spraener.prjxp.mcp.SemanticNodeView;
import de.spraener.prjxp.mcp.SemanticOverviewView;
import dev.langchain4j.agent.tool.ToolSpecification;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PrjxpToolRegistrationTest {

    @Mock
    private PrjxpToolService mcpTool;

    private ToolRegistry registry;
    private PrjxpToolRegistration registration;

    @BeforeEach
    void setUp() {
        registry = new ToolRegistry(new GroovyToolExecutor());
        registration = new PrjxpToolRegistration(registry, mcpTool);
        registration.registerTools();
    }

    private String execute(String tool, Map<String, Object> params) {
        return registry.execute(tool, params);
    }

    @Test
    void registersAllTools() {
        assertThat(registry.getTools()).extracting(ToolDefinition::getName)
                .containsExactly("vectorSearch", "grep", "readFile", "readBySignature", "listProjects", "listFiles",
                        "graphFile", "graphNode", "graphSearch", "listConfig", "graphCluster", "graphClusterOverview",
                        "semanticGraphCluster", "semanticGraphNode", "semanticGraphOverview", "readChunks");
    }

    @Test
    void registeringTwiceDoesNotThrowButKeepsFirstRegistration() {
        // The second run hits name collisions — they must be logged, not thrown
        registration.registerTools();

        assertThat(registry.getTools()).hasSize(16);
    }

    @Test
    void toolSpecificationsCarryTypedSchema() {
        List<ToolSpecification> specs = registry.specifications();

        ToolSpecification grep = specs.stream().filter(s -> s.name().equals("grep")).findFirst().orElseThrow();
        assertThat(grep.parameters().required()).containsExactly("query", "project");
        // grep -n default (ContentLevel.FULL); contentLevel=names opts into the file list
        assertThat(grep.parameters().properties()).containsKeys("query", "project", "language", "limit", "includeTests", "contentLevel");

        ToolSpecification vectorSearch = specs.stream()
                .filter(s -> s.name().equals("vectorSearch")).findFirst().orElseThrow();
        assertThat(vectorSearch.parameters().required()).containsExactly("userQuestion", "projectName");
        assertThat(vectorSearch.parameters().properties()).containsKeys("userQuestion", "projectName", "similarity", "maxResults", "includeTests");
        assertThat(vectorSearch.parameters().properties()).doesNotContainKey("contentLevel").doesNotContainKey("skeletonsOnly");

        ToolSpecification readFile = specs.stream()
                .filter(s -> s.name().equals("readFile")).findFirst().orElseThrow();
        assertThat(readFile.parameters().properties()).containsKeys("file", "project", "offset", "limit", "full");

        ToolSpecification graphCluster = specs.stream()
                .filter(s -> s.name().equals("graphCluster")).findFirst().orElseThrow();
        assertThat(graphCluster.parameters().required()).containsExactly("clusterId", "project");
        assertThat(graphCluster.parameters().properties()).containsKeys("clusterId", "project", "topN");

        ToolSpecification graphClusterOverview = specs.stream()
                .filter(s -> s.name().equals("graphClusterOverview")).findFirst().orElseThrow();
        assertThat(graphClusterOverview.parameters().required()).containsExactly("project");
        assertThat(graphClusterOverview.parameters().properties()).containsKeys("project", "topN");

        ToolSpecification semanticNode = specs.stream()
                .filter(s -> s.name().equals("semanticGraphNode")).findFirst().orElseThrow();
        assertThat(semanticNode.parameters().required()).containsExactly("nodeId", "project");
        assertThat(semanticNode.parameters().properties()).containsKeys("nodeId", "project", "maxEdges");

        ToolSpecification readChunks = specs.stream()
                .filter(s -> s.name().equals("readChunks")).findFirst().orElseThrow();
        assertThat(readChunks.parameters().required()).containsExactly("project", "ids");
        assertThat(readChunks.parameters().properties()).containsKeys("project", "ids", "offset", "limit");
    }

    @Test
    void descriptionsShareTheSingleSourceOfTruth() {
        // The hub chat path must carry exactly the same tool text as the MCP path (PrjxpToolDocs).
        Map<String, String> expected = Map.ofEntries(
                Map.entry("vectorSearch", PrjxpToolDocs.VECTOR_SEARCH),
                Map.entry("grep", PrjxpToolDocs.GREP),
                Map.entry("readFile", PrjxpToolDocs.READ_FILE),
                Map.entry("readBySignature", PrjxpToolDocs.READ_BY_SIGNATURE),
                Map.entry("listProjects", PrjxpToolDocs.LIST_PROJECTS),
                Map.entry("listFiles", PrjxpToolDocs.LIST_FILES),
                Map.entry("graphFile", PrjxpToolDocs.GRAPH_FILE),
                Map.entry("graphNode", PrjxpToolDocs.GRAPH_NODE),
                Map.entry("graphSearch", PrjxpToolDocs.GRAPH_SEARCH),
                Map.entry("listConfig", PrjxpToolDocs.LIST_CONFIG),
                Map.entry("graphCluster", PrjxpToolDocs.GRAPH_CLUSTER),
                Map.entry("graphClusterOverview", PrjxpToolDocs.GRAPH_CLUSTER_OVERVIEW),
                Map.entry("semanticGraphCluster", PrjxpToolDocs.SEMANTIC_GRAPH_CLUSTER),
                Map.entry("semanticGraphNode", PrjxpToolDocs.SEMANTIC_GRAPH_NODE),
                Map.entry("semanticGraphOverview", PrjxpToolDocs.SEMANTIC_GRAPH_OVERVIEW),
                Map.entry("readChunks", PrjxpToolDocs.READ_CHUNKS));

        for (ToolSpecification spec : registry.specifications()) {
            assertThat(spec.description())
                    .as("tool '%s' description", spec.name())
                    .isEqualTo(expected.get(spec.name()));
        }
    }

    // ==================== vectorSearch ====================

    @Test
    void vectorSearchPassesTypedArguments() {
        when(mcpTool.vectorSearch(eq("find foo"), eq("p1"), eq(0.7), eq(5), any(), any(), any())).thenReturn("ctx");

        String result = execute("vectorSearch", Map.of(
                "userQuestion", "find foo", "projectName", "p1",
                "similarity", 0.7, "maxResults", 5));

        assertThat(result).contains("ctx");
    }

    @Test
    void vectorSearchCoercesStringNumbers() {
        when(mcpTool.vectorSearch(eq("q"), any(), eq(0.9), eq(3), any(), any(), any())).thenReturn("ctx");

        execute("vectorSearch", Map.of(
                "userQuestion", "q", "similarity", "0.9", "maxResults", "3"));

        verify(mcpTool).vectorSearch(eq("q"), any(), eq(0.9), eq(3), any(), any(), any());
    }

    @Test
    void vectorSearchPassesIncludeTestsThrough() {
        when(mcpTool.vectorSearch(eq("q"), any(), any(), any(), any(), eq(true), any())).thenReturn("ctx");

        execute("vectorSearch", Map.of("userQuestion", "q", "includeTests", true));

        verify(mcpTool).vectorSearch(eq("q"), any(), any(), any(), any(), eq(true), any());
    }

    @Test
    void vectorSearchWithoutQuestionReturnsError() {
        assertThat(execute("vectorSearch", Map.of())).startsWith("ERROR:");
    }

    // ==================== grep ====================

    @Test
    void grepFormatsHits() {
        // the level is explicitly NAMES: one "count  path" line per file, no content
        SearchHit hit = new SearchHit("9  Foo.java", 9.0, "Foo.java", null, null,
                "9  Foo.java", "grep", Map.of());
        when(mcpTool.grepResult(eq("foo"), eq("p1"), any(), any(), any(), eq(ContentLevel.NAMES)))
                .thenReturn(GrepResult.of(List.of(hit), 1));

        String result = execute("grep", Map.of("query", "foo", "project", "p1", "contentLevel", "names"));

        assertThat(result).isEqualTo("Foo.java\n");
    }

    @Test
    void grepNamesRendersOneLinePerFile() {
        SearchHit hit = new SearchHit("9  Foo.java", 9.0, "Foo.java", null, null,
                "9  Foo.java", "grep", Map.of());
        when(mcpTool.grepResult(eq("foo"), eq("p1"), any(), any(), any(), eq(ContentLevel.NAMES)))
                .thenReturn(GrepResult.of(List.of(hit), 1));

        String result = execute("grep", Map.of("query", "foo", "project", "p1", "contentLevel", "names"));

        assertThat(result).isEqualTo("Foo.java\n");
        assertThat(result).doesNotContain("Result 1:").doesNotContain("{");
    }

    @Test
    void grepAppendsTruncationNote() {
        SearchHit hit = new SearchHit("chunk-1", 0.9, "Foo.java", 10, 20, "public void foo()", "java", Map.of());
        when(mcpTool.grepResult(eq("foo"), eq("p1"), any(), any(), any(), eq(ContentLevel.NAMES)))
                .thenReturn(GrepResult.of(List.of(hit), 3));

        String result = execute("grep", Map.of("query", "foo", "project", "p1", "contentLevel", "names"));

        assertThat(result).contains("showing 1 of 3");
        assertThat(result).contains("2 more not shown");
    }

    @Test
    void grepWithoutHitsMentionsProject() {
        when(mcpTool.grepResult(any(), eq("p1"), any(), any(), any(), any()))
                .thenReturn(GrepResult.of(List.of(), 0));

        String result = execute("grep", Map.of("query", "nothing", "project", "p1"));

        assertThat(result).contains("No results found");
        assertThat(result).contains("p1");
    }

    @Test
    void grepPassesIncludeTestsThrough() {
        when(mcpTool.grepResult(eq("q"), any(), any(), any(), eq(false), eq(ContentLevel.NAMES)))
                .thenReturn(GrepResult.of(List.of(), 0));

        execute("grep", Map.of("query", "q", "includeTests", false, "contentLevel", "names"));

        verify(mcpTool).grepResult(eq("q"), any(), any(), any(), eq(false), eq(ContentLevel.NAMES));
    }

    @Test
    void grepWithoutQueryReturnsError() {
        assertThat(execute("grep", Map.of())).startsWith("ERROR:");
    }

    // ==================== readFile ====================

    @Test
    void readFileRendersContent() {
        FileView view = new FileView("Foo.java", "java", 2, "class Foo {}", false, 1, 1, List.of(), null);
        when(mcpTool.readFile(eq("Foo.java"), any(), any(), any(), any())).thenReturn(view);

        String result = execute("readFile", Map.of("file", "Foo.java"));

        assertThat(result).contains("File: Foo.java");
        assertThat(result).contains("Total lines: 1");
        assertThat(result).contains("--- FILE CONTENT ---");
        assertThat(result).contains("class Foo {}");
    }

    @Test
    void readFileReportsError() {
        when(mcpTool.readFile(any(), any(), any(), any(), any()))
                .thenReturn(FileView.error("X.java", "not found"));

        assertThat(execute("readFile", Map.of("file", "X.java"))).contains("ERROR reading file: not found");
    }

    @Test
    void readFileListsCandidatesWhenAmbiguous() {
        when(mcpTool.readFile(any(), any(), any(), any(), any()))
                .thenReturn(FileView.ambiguous("Foo.java", List.of("a/Foo.java", "b/Foo.java")));

        String result = execute("readFile", Map.of("file", "Foo.java"));

        assertThat(result).contains("Ambiguous file path");
        assertThat(result).contains("a/Foo.java");
        assertThat(result).contains("b/Foo.java");
    }

    @Test
    void readFilePassesFullThrough() {
        when(mcpTool.readFile(any(), any(), any(), any(), any()))
                .thenReturn(FileView.error("X.java", "not found"));

        execute("readFile", Map.of("file", "X.java", "full", true));

        verify(mcpTool).readFile("X.java", null, null, null, true);
    }

    @Test
    void readFileWithoutFileReturnsError() {
        assertThat(execute("readFile", Map.of())).startsWith("ERROR:");
    }

    // ==================== readBySignature ====================

    @Test
    void readBySignatureRendersMatches() {
        MethodView match = new MethodView("com.example.Foo#bar", "Foo.java", 5, 9, "/** doc */", "void bar() {}");
        when(mcpTool.readBySignature(eq("bar"), any(), any(), any(), any()))
                .thenReturn(new SymbolReadResult(List.of(match), List.of("com.other.Foo#bar"), null));

        String result = execute("readBySignature", Map.of("method", "bar"));

        assertThat(result).contains("FQN: com.example.Foo#bar");
        assertThat(result).contains("Lines: 5-9");
        assertThat(result).contains("/** doc */");
        assertThat(result).contains("void bar() {}");
        assertThat(result).contains("com.other.Foo#bar");
    }

    @Test
    void readBySignatureWithoutMatches() {
        when(mcpTool.readBySignature(any(), any(), any(), any(), any()))
                .thenReturn(new SymbolReadResult(List.of(), List.of(), null));

        assertThat(execute("readBySignature", Map.of("method", "nope"))).contains("No matches found");
    }

    @Test
    void readBySignatureReportsError() {
        when(mcpTool.readBySignature(any(), any(), any(), any(), any()))
                .thenReturn(SymbolReadResult.error("index missing"));

        assertThat(execute("readBySignature", Map.of("method", "bar"))).contains("ERROR reading symbol: index missing");
    }

    @Test
    void readBySignatureWithoutMethodReturnsError() {
        assertThat(execute("readBySignature", Map.of())).startsWith("ERROR:");
    }

    // ==================== listProjects ====================

    @Test
    void listProjectsJoinsNames() {
        when(mcpTool.listProjects()).thenReturn(List.of(
                new ProjectSummary("a", null),
                new ProjectSummary("b", null)));

        assertThat(execute("listProjects", Map.of())).isEqualTo("a, b");
    }

    @Test
    void listProjectsFormatsTimestamp() {
        when(mcpTool.listProjects()).thenReturn(List.of(
                new ProjectSummary("a", 1700000000000L),
                new ProjectSummary("b", null)));

        assertThat(execute("listProjects", Map.of()))
                .isEqualTo("a (last updated: " + Instant.ofEpochMilli(1700000000000L).toString() + "), b");
    }

    @Test
    void listProjectsWhenEmpty() {
        when(mcpTool.listProjects()).thenReturn(List.of());

        assertThat(execute("listProjects", Map.of())).isEqualTo("No searchable projects available.");
    }

    // ==================== listFiles ====================

    @Test
    void listFilesFormatsPaths() {
        when(mcpTool.listFilesResult(any(), any(), any()))
                .thenReturn(new FileListResult(List.of("src/a.java", "src/b.java"), false));

        String result = execute("listFiles", Map.of("path", "src"));

        assertThat(result).contains("Found 2 file(s)");
        assertThat(result).contains("src/a.java");
        assertThat(result).contains("src/b.java");
    }

    @Test
    void listFilesMentionsTruncation() {
        when(mcpTool.listFilesResult(any(), any(), any()))
                .thenReturn(new FileListResult(List.of("src/a.java"), true));

        String result = execute("listFiles", Map.of());

        assertThat(result).contains("truncated");
    }

    @Test
    void listFilesWithoutMatches() {
        when(mcpTool.listFilesResult(any(), any(), any())).thenReturn(new FileListResult(List.of(), false));

        assertThat(execute("listFiles", Map.of())).contains("No files found");
    }

    // ==================== graphFile / graphNode ====================

    @Test
    void graphFileToolFormatsView() {
        GraphView view = new GraphView("demo", "src/A.java", "demo.A", "c0", 0.9,
                List.of(new GraphNeighbor(EdgeType.IMPORT, "demo.B", "src/B.java", false)),
                List.of(new GraphNeighbor(EdgeType.EXTENDS, "demo.C", "src/C.java", false)),
                List.of(), null, 1, 1, null, null);
        when(mcpTool.graphFileView(eq("src/A.java"), any(), any(), any(), any(), any())).thenReturn(view);

        String result = execute("graphFile", Map.of("file", "src/A.java"));

        assertThat(result).contains("File: src/A.java");
        assertThat(result).contains("demo.A");
        assertThat(result).contains("cluster:c0");
        assertThat(result).contains("weight:0.90");
        assertThat(result).contains("IMPORT -> demo.B");
        assertThat(result).contains("[src/B.java]");
        assertThat(result).contains("<- EXTENDS  demo.C");
    }

    @Test
    void graphFileToolShowsTotalsAndTruncationHint() {
        // 120 outgoing edges, page of 30 -> header must show the full count and the truncation hint
        GraphView view = new GraphView("demo", "src/A.java", "demo.A", "c0", 0.9,
                List.of(new GraphNeighbor(EdgeType.IMPORT, "demo.B", "src/B.java", false)),
                List.of(),
                List.of(), null, 120, 0, null, null);
        when(mcpTool.graphFileView(eq("src/A.java"), any(), any(), any(), any(), any())).thenReturn(view);

        String result = execute("graphFile", Map.of("file", "src/A.java"));

        assertThat(result).contains("[out:120, in:0]");
        assertThat(result).contains("page truncated");
    }

    @Test
    void graphFileToolShowsTotalsWithoutHintWhenComplete() {
        GraphView view = new GraphView("demo", "src/A.java", "demo.A", "c0", 0.9,
                List.of(new GraphNeighbor(EdgeType.IMPORT, "demo.B", "src/B.java", false)),
                List.of(),
                List.of(), null, 1, 0, null, null);
        when(mcpTool.graphFileView(eq("src/A.java"), any(), any(), any(), any(), any())).thenReturn(view);

        String result = execute("graphFile", Map.of("file", "src/A.java"));

        assertThat(result).contains("[out:1, in:0]");
        assertThat(result).doesNotContain("page truncated");
    }

    @Test
    void graphFileToolRendersError() {
        when(mcpTool.graphFileView(any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphView.unavailable("Graph nicht verfügbar, bitte reindexieren"));

        assertThat(execute("graphFile", Map.of("file", "src/A.java")))
                .isEqualTo("ERROR: Graph nicht verfügbar, bitte reindexieren");
    }

    @Test
    void graphFileToolRendersCandidates() {
        when(mcpTool.graphFileView(any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphView.ambiguous("demo", "A.java", List.of("src/x/A.java", "src/y/A.java")));

        String result = execute("graphFile", Map.of("file", "A.java"));

        assertThat(result).contains("Ambiguous");
        assertThat(result).contains("src/x/A.java");
        assertThat(result).contains("src/y/A.java");
    }

    @Test
    void graphFileToolRendersNullView() {
        when(mcpTool.graphFileView(any(), any(), any(), any(), any(), any())).thenReturn(null);

        assertThat(execute("graphFile", Map.of("file", "src/A.java"))).isEqualTo("No graph view returned.");
    }

    @Test
    void graphNodeToolRendersNodeHeaderWhenNoFile() {
        GraphView view = new GraphView("demo", null, "demo.A", null, null,
                List.of(), List.of(), List.of(), null, null, null, null, null);
        when(mcpTool.graphNodeView(any(), any(), any(), any(), any(), any())).thenReturn(view);

        String result = execute("graphNode", Map.of("symbol", "demo.A"));

        assertThat(result).contains("Node: demo.A");
        assertThat(result).contains("(no edges)");
    }

    @Test
    void graphNodeToolRequiresSymbol() {
        assertThat(execute("graphNode", Map.of()))
                .isEqualTo("ERROR: 'symbol' parameter is required for graphNode.");
        verifyNoInteractions(mcpTool);
    }

    // ---- Efficiency measure 5: contentLevel=AGGREGATED rendering ----

    @Test
    void graphNodeToolRendersAggregatedView() {
        GraphView view = new GraphView("demo", null, "core.Model", "c0", 1.0,
                List.of(), List.of(), List.of(), null, 2, 7,
                List.of(new GraphAggregate("core", 1, 1, Map.of(EdgeType.IMPORT, 1),
                        List.of(new GraphAggregate.ClassCount("core.A", 1)))),
                List.of(
                        new GraphAggregate("core", 4, 2,
                                Map.of(EdgeType.IMPORT, 2, EdgeType.PARAM, 1, EdgeType.RETURN, 1),
                                List.of(new GraphAggregate.ClassCount("core.A", 3),
                                        new GraphAggregate.ClassCount("core.B", 1))),
                        new GraphAggregate("web", 3, 3,
                                Map.of(EdgeType.IMPORT, 1, EdgeType.CALL, 1, EdgeType.FIELD, 1),
                                List.of(new GraphAggregate.ClassCount("web.C", 1),
                                        new GraphAggregate.ClassCount("web.D", 1),
                                        new GraphAggregate.ClassCount("web.E", 1)))));
        when(mcpTool.graphNodeView(any(), any(), any(), any(), any(), any())).thenReturn(view);

        String result = execute("graphNode", Map.of("symbol", "core.Model", "contentLevel", "AGGREGATED"));

        assertThat(result).contains("Aggregated by module");
        assertThat(result).contains("core: 4 edges, 2 classes");
        assertThat(result).contains("IMPORT 2");
        assertThat(result).contains("core.A(3)");
        assertThat(result).contains("web: 3 edges, 3 classes");
        // the aggregation is complete by construction: no misleading hints
        assertThat(result).doesNotContain("(no edges)");
        assertThat(result).doesNotContain("page truncated");
    }

    @Test
    void graphNodeToolPassesContentLevelThrough() {
        when(mcpTool.graphNodeView(any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphView.unavailable("Graph nicht verfügbar, bitte reindexieren"));

        execute("graphNode", Map.of("symbol", "demo.A", "contentLevel", "AGGREGATED"));

        verify(mcpTool).graphNodeView("demo.A", null, null, null, null, "AGGREGATED");
    }

    @Test
    void graphFileToolPassesContentLevelThrough() {
        when(mcpTool.graphFileView(any(), any(), any(), any(), any(), any()))
                .thenReturn(GraphView.unavailable("Graph nicht verfügbar, bitte reindexieren"));

        execute("graphFile", Map.of("file", "src/A.java", "contentLevel", "AGGREGATED"));

        verify(mcpTool).graphFileView("src/A.java", null, null, null, null, "AGGREGATED");
    }

    @Test
    void graphNodeSpecificationCarriesContentLevel() {
        ToolSpecification spec = registry.specifications().stream()
                .filter(s -> s.name().equals("graphNode")).findFirst().orElseThrow();

        assertThat(spec.parameters().properties()).containsKeys("symbol", "project", "maxEdges", "includeExternal", "offset", "contentLevel");
    }

    // ==================== graphCluster ====================

    @Test
    void graphClusterToolFormatsView() {
        ClusterView view = new ClusterView("demo", "c0", 3,
                List.of(new ClusterMember("demo.A", "src/A.java", 0.9, 2, 3),
                        new ClusterMember("demo.B", "src/B.java", 0.5, 1, 1)),
                null);
        when(mcpTool.graphCluster(eq("c0"), any(), any())).thenReturn(view);

        String result = execute("graphCluster", Map.of("clusterId", "c0", "project", "demo"));

        assertThat(result).contains("Cluster c0 — 3 members (top 2):");
        assertThat(result).contains("0.90  in=2 out=3  demo.A  (src/A.java)");
        assertThat(result).contains("0.50  in=1 out=1  demo.B  (src/B.java)");
    }

    @Test
    void graphClusterToolRendersError() {
        when(mcpTool.graphCluster(any(), any(), any()))
                .thenReturn(ClusterView.unavailable("Cluster nicht gefunden: c9"));

        assertThat(execute("graphCluster", Map.of("clusterId", "c9", "project", "demo")))
                .isEqualTo("ERROR: Cluster nicht gefunden: c9");
    }

    @Test
    void graphClusterToolRequiresClusterId() {
        assertThat(execute("graphCluster", Map.of()))
                .isEqualTo("ERROR: 'clusterId' parameter is required for graphCluster.");
        verifyNoInteractions(mcpTool);
    }

    // ==================== graphClusterOverview ====================

    @Test
    void graphClusterOverviewToolFormatsView() {
        ClusterOverviewView view = new ClusterOverviewView("demo", 3,
                List.of(new ClusterSummary("c0", 3, List.of("demo.A", "demo.B", "demo.C")),
                        new ClusterSummary("c1", 2, List.of("demo.D", "demo.E"))),
                null);
        when(mcpTool.graphClusterOverview(any(), any())).thenReturn(view);

        String result = execute("graphClusterOverview", Map.of("project", "demo"));

        assertThat(result).contains("Clusters: 3 total, top 2 largest:");
        assertThat(result).contains("c0  (3 members):  demo.A, demo.B, demo.C");
        assertThat(result).contains("c1  (2 members):  demo.D, demo.E");
    }

    @Test
    void graphClusterOverviewToolRendersError() {
        when(mcpTool.graphClusterOverview(any(), any()))
                .thenReturn(ClusterOverviewView.unavailable("Graph nicht verfügbar, bitte reindexieren"));

        assertThat(execute("graphClusterOverview", Map.of("project", "demo")))
                .isEqualTo("ERROR: Graph nicht verfügbar, bitte reindexieren");
    }

    @Test
    void semanticGraphClusterToolFormatsMembers() {
        when(mcpTool.semanticGraphCluster(eq("s3"), eq("demo"), eq(5)))
                .thenReturn(new SemanticClusterView("semantic", "demo", "s3", 1,
                        List.of(new SemanticMember("node-1", "src/A.md", "text/markdown", "preview")), null));

        String result = execute("semanticGraphCluster",
                Map.of("clusterId", "s3", "project", "demo", "topN", 5));

        assertThat(result).contains("Semantic cluster: s3", "Total members: 1", "node-1", "preview");
        verify(mcpTool).semanticGraphCluster("s3", "demo", 5);
    }

    @Test
    void semanticGraphNodeToolFormatsNeighbours() {
        when(mcpTool.semanticGraphNode(eq("node-1"), eq("demo"), eq(5)))
                .thenReturn(new SemanticNodeView("semantic", "demo", "node-1", "src/A.md",
                        "text/markdown", "s3",
                        List.of(new SemanticNeighbor("node-2", "src/B.java", "text/x-java-code", 0.96)), null));

        String result = execute("semanticGraphNode",
                Map.of("nodeId", "node-1", "project", "demo", "maxEdges", 5));

        assertThat(result).contains("Semantic node: node-1", "Semantic cluster: s3", "node-2",
                "score=0.9600", "src/B.java");
        verify(mcpTool).semanticGraphNode("node-1", "demo", 5);
    }

    @Test
    void semanticGraphOverviewToolFormatsSummaryAndWarning() {
        when(mcpTool.semanticGraphOverview("demo", 3))
                .thenReturn(new SemanticOverviewView("semantic", "demo", 1,
                        List.of(new SemanticClusterSummary("s3", 2, List.of("a.md", "B.java"))),
                        "model-v1", "sidecar warning", null));

        String result = execute("semanticGraphOverview", Map.of("project", "demo", "topN", 3));

        assertThat(result).contains("Semantic clusters: 1", "Embedding model: model-v1",
                "sidecar warning", "s3 (2 members)");
        verify(mcpTool).semanticGraphOverview("demo", 3);
    }

    @Test
    void semanticGraphClusterRequiresClusterId() {
        assertThat(execute("semanticGraphCluster", Map.of("project", "demo")))
                .isEqualTo("ERROR: 'clusterId' parameter is required for semanticGraphCluster.");
    }

    @Test
    void readChunksToolDelegatesAndFormatsContent() {
        when(mcpTool.readChunks(eq("demo"), eq("c1,c2"), isNull(), isNull()))
                .thenReturn("## c1\nbody one\n\n## c2\nbody two");

        String result = execute("readChunks", Map.of("project", "demo", "ids", "c1,c2"));

        assertThat(result).contains("## c1", "body one", "## c2", "body two");
        verify(mcpTool).readChunks("demo", "c1,c2", null, null);
    }

    @Test
    void readChunksPassesPagingParametersThrough() {
        when(mcpTool.readChunks("demo", "c1", 11, 20)).thenReturn("## c1\npage");

        String result = execute("readChunks", Map.of(
                "project", "demo", "ids", "c1", "offset", 11, "limit", 20));

        assertThat(result).contains("page");
        verify(mcpTool).readChunks("demo", "c1", 11, 20);
    }

    @Test
    void readChunksRequiresIds() {
        assertThat(execute("readChunks", Map.of("project", "demo")))
                .isEqualTo("ERROR: 'project' and 'ids' are required for readChunks.");
        verifyNoInteractions(mcpTool);
    }

    // ==================== graphSearch / listConfig ====================

    @Test
    void graphSearchSchemaRequiresQuestionAndProject() {
        ToolSpecification spec = registry.specifications().stream()
                .filter(s -> s.name().equals("graphSearch")).findFirst().orElseThrow();

        assertThat(spec.parameters().required()).containsExactly("question", "project");
        assertThat(spec.parameters().properties())
                .containsKeys("question", "project", "mode", "depth", "tokenBudget", "contextFilter", "maxSeeds");
    }

    @Test
    void graphSearchDelegatesToMcpTool() {
        when(mcpTool.graphSearch("PxChunk", "demo", "dfs", 2, 500, List.of("CONTAINS"), 2))
                .thenReturn("graph text");

        String result = execute("graphSearch", Map.of(
                "question", "PxChunk", "project", "demo", "mode", "dfs", "depth", 2,
                "tokenBudget", 500, "contextFilter", List.of("CONTAINS"), "maxSeeds", 2));

        assertThat(result).isEqualTo("graph text");
        verify(mcpTool).graphSearch("PxChunk", "demo", "dfs", 2, 500, List.of("CONTAINS"), 2);
    }

    @Test
    void graphSearchWithoutQuestionReturnsError() {
        assertThat(execute("graphSearch", Map.of())).startsWith("ERROR:");
    }

    @Test
    void listConfigSchemaRequiresProject() {
        ToolSpecification spec = registry.specifications().stream()
                .filter(s -> s.name().equals("listConfig")).findFirst().orElseThrow();

        assertThat(spec.parameters().required()).containsExactly("project");
        assertThat(spec.parameters().properties()).containsKeys("project", "tokenBudget");
    }

    @Test
    void listConfigDelegatesToMcpTool() {
        when(mcpTool.listConfig("demo", 500)).thenReturn("config text");

        assertThat(execute("listConfig", Map.of("project", "demo", "tokenBudget", 500)))
                .isEqualTo("config text");
        verify(mcpTool).listConfig("demo", 500);
    }

    @Test
    void graphToolsExposeTheTokenBudget() {
        for (String name : List.of("vectorSearch", "graphFile", "graphNode")) {
            ToolSpecification spec = registry.specifications().stream()
                    .filter(s -> s.name().equals(name)).findFirst().orElseThrow();
            assertThat(spec.parameters().properties())
                    .as("tokenBudget on %s", name)
                    .containsKey("tokenBudget");
        }
    }

    // ==================== argument coercion & truncation ====================

    @Test
    void stringIgnoresBlankAndNullLiterals() {
        assertThat(PrjxpToolRegistration.string(Map.of("a", "  "), "a")).isNull();
        assertThat(PrjxpToolRegistration.string(Map.of("a", "null"), "a")).isNull();
        assertThat(PrjxpToolRegistration.string(Map.of("a", " x "), "a")).isEqualTo("x");
        assertThat(PrjxpToolRegistration.string(null, "a")).isNull();
    }

    @Test
    void numericCoercionHandlesGarbage() {
        assertThat(PrjxpToolRegistration.integer(Map.of("a", "nope"), "a")).isNull();
        assertThat(PrjxpToolRegistration.number(Map.of("a", "nope"), "a")).isNull();
        assertThat(PrjxpToolRegistration.integer(Map.of("a", 7L), "a")).isEqualTo(7);
        assertThat(PrjxpToolRegistration.number(Map.of("a", 1), "a")).isEqualTo(1.0d);
        assertThat(PrjxpToolRegistration.bool(Map.of("a", "true"), "a")).isTrue();
        assertThat(PrjxpToolRegistration.bool(Map.of(), "a")).isNull();
    }

    @Test
    void truncateAppendsMarker() {
        String text = "x".repeat(50);

        assertThat(PrjxpToolRegistration.truncate(text, 100)).isEqualTo(text);
        assertThat(PrjxpToolRegistration.truncate(text, 10)).startsWith("xxxxxxxxxx").contains("truncated, total 50");
        assertThat(PrjxpToolRegistration.truncate(null, 10)).isEqualTo("(null)");
    }
}
