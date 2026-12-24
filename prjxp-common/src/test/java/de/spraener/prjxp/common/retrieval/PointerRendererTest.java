package de.spraener.prjxp.common.retrieval;

import de.spraener.prjxp.common.graph.SignatureMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.ScoredChunk;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class PointerRendererTest {

    private final PointerRenderer renderer = new PointerRenderer();

    // ---- Efficiency measure 1: NAMES (filenames-only) enumeration ----

    @Test
    void renderNamesListsDistinctFilesInFirstSeenOrder() {
        String out = PointerRenderer.renderNames(List.of(
                new ScoredChunk(chunk("a", "src/A.java", null), 0.9),
                new ScoredChunk(chunk("b", "src/B.java", null), 0.8),
                new ScoredChunk(chunk("a2", "src/A.java", null), 0.7)));   // duplicate file

        assertThat(out).isEqualTo("src/A.java\nsrc/B.java");
    }

    @Test
    void renderNamesUsesParentForFilelessDependencyChunk() {
        PxChunk dependency = chunk("de.ex.Foo.dependencies", null, null);
        dependency.setParent("de.ex.Foo");   // real dependency chunks carry the parent type, no file

        String out = PointerRenderer.renderNames(List.of(
                new ScoredChunk(dependency, 0.9),
                new ScoredChunk(chunk("x", "src/X.java", null), 0.8)));

        assertThat(out).isEqualTo("de.ex.Foo\nsrc/X.java");
    }

    @Test
    void renderNamesOmitsChunksWithoutFileOrParent() {
        String out = PointerRenderer.renderNames(List.of(
                new ScoredChunk(chunk("orphan", null, null), 0.9),
                new ScoredChunk(chunk("blank", "   ", null), 0.8),
                new ScoredChunk(chunk("real", "src/Real.java", null), 0.7)));

        assertThat(out).isEqualTo("src/Real.java");
    }

    @Test
    void renderNamesEmptyForEmptyInput() {
        assertThat(PointerRenderer.renderNames(List.of())).isEmpty();
    }

    /**
     * A chunk id of the form {@code <file>#<unit>} addresses a statement inside the file. The
     * heading must show that unit, otherwise every theorem of a chapter renders identically and
     * the reader cannot tell which one the hit is.
     */
    @Test
    void unitAddressedChunkShowsTheUnitInTheHeading() {
        PxChunk chunk = chunk("ch-der.tex#thm:mvt", "ch-der.tex", Map.of());

        String block = renderer.render("mathematik", chunk, 0.92);

        assertThat(block).startsWith("## ch-der.tex#thm:mvt\n");
        assertThat(block).contains("chunk_id: \"ch-der.tex#thm:mvt\"");
    }

    @Test
    void docChunkFullBlock() {
        PxChunk chunk = chunk("docs/a.md:3:07", "docs/a.md", Map.of(
                "hierarchy", "Architektur > Persistence",
                "semantic_cluster_id", "s14",
                "semantic_node_id", "NODE1",
                "keywords", "jta, hikari",
                "cluster_keywords", "jta, pool"));

        String block = renderer.render("prjxp", chunk, 0.84);

        assertThat(block).isEqualTo("""
                ## docs/a.md
                chunk_id: "docs/a.md:3:07"
                score: 0.84
                chapter: "Architektur > Persistence"
                → readFile("docs/a.md")
                """);
        assertThat(block).doesNotContain("project_id:")
                .doesNotContain("file:")
                .doesNotContain("cluster_")
                .doesNotContain("keywords")
                .doesNotContain("semanticGraphNode");
    }

    @Test
    void codeMethodChunk() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("graph_node", "de.ex.Foo#bar(java.lang.String)");
        metadata.put("java_code_section", "method");
        metadata.put("leiden_cluster_id", "c7");
        metadata.put("ast_neighbours", "de.ex.Foo" + SignatureMetadata.LIST_SEPARATOR + "de.ex.Bar#baz()");
        PxChunk chunk = chunk("de.ex.Foo.bar(int, String)", "src/de/ex/Foo.java", metadata);

        String block = renderer.render("prjxp", chunk, 0.91);

        assertThat(block).isEqualTo("""
                ## src/de/ex/Foo.java
                chunk_id: "de.ex.Foo.bar(int, String)"
                score: 0.91
                → readFile("src/de/ex/Foo.java")
                → readBySignature("bar", "de.ex.Foo")
                → graphNode("de.ex.Foo")
                """);
        assertThat(block).doesNotContain("chapter:")
                .doesNotContain("cluster_id:")
                .doesNotContain("neighbours:");
    }

    @Test
    void codeClassFrame() {
        PxChunk chunk = chunk("de.ex.Foo", "src/de/ex/Foo.java",
                Map.of("graph_node", "de.ex.Foo", "java_code_section", "classFrame"));

        String block = renderer.render("prjxp", chunk, 0.5);

        assertThat(block).contains("→ readBySignature(\"de.ex.Foo\")");
        assertThat(block).contains("→ graphNode(\"de.ex.Foo\")");
        assertThat(block).doesNotContain("readBySignature(\"de.ex.Foo\", ");
    }

    @Test
    void titleFallsBackToGraphNodeThenId() {
        PxChunk codeOnly = chunk("legacy-code-id", null,
                Map.of("graph_node", "de.ex.Foo", "java_code_section", "classFrame"));
        assertThat(renderer.render("prjxp", codeOnly, 0.4)).startsWith("## de.ex.Foo\n");

        PxChunk idOnly = chunk("plain-id", null, null);
        assertThat(renderer.render("prjxp", idOnly, 0.4)).startsWith("## plain-id\n");
    }

    @Test
    void missingFieldsOmitted() {
        PxChunk chunk = chunk("plain-id", null, null);

        String block = renderer.render("prjxp", chunk, 0.42);

        assertThat(block).isEqualTo("""
                ## plain-id
                chunk_id: "plain-id"
                score: 0.42
                """);
        assertThat(block).doesNotContain("project_id:");
        assertThat(block).doesNotContain("file:");
        assertThat(block).doesNotContain("chapter:");
        assertThat(block).doesNotContain("cluster_id:");
        assertThat(block).doesNotContain("keywords:");
        assertThat(block).doesNotContain("neighbours:");
        assertThat(block).doesNotContain("→");
    }

    @Test
    void blankValuesAreTreatedAsMissing() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("hierarchy", "   ");
        metadata.put("keywords", " , ");
        metadata.put("semantic_node_id", "");
        PxChunk chunk = chunk("blanky", "   ", metadata);

        String block = renderer.render(null, chunk, 0.1);

        assertThat(block).isEqualTo("""
                ## blanky
                chunk_id: "blanky"
                score: 0.10
                """);
    }

    @Test
    void fallbackGraphNodeUsedOnlyWhenMetadataIsMissing() {
        PxChunk dependency = chunk("de.ex.Foo.dependencies", null, null);

        String block = renderer.render("prjxp", dependency, 0.5, "de.ex.Foo");

        assertThat(block).contains("→ readBySignature(\"de.ex.Foo\")")
                .contains("→ graphNode(\"de.ex.Foo\")")
                .doesNotContain("chapter:")
                .doesNotContain("readFile");

        PxChunk ownNode = chunk("de.ex.Foo#bar()", "Foo.java",
                Map.of("graph_node", "de.ex.Foo#bar()", "java_code_section", "method"));
        assertThat(renderer.render("prjxp", ownNode, 0.5, "de.ex.Other"))
                .contains("→ graphNode(\"de.ex.Foo\")")
                .doesNotContain("de.ex.Other");
    }

    @Test
    void blankFallbackGraphNodeIsIgnored() {
        PxChunk dependency = chunk("de.ex.Foo.dependencies", null, null);

        String block = renderer.render("prjxp", dependency, 0.5, "   ");

        assertThat(block).doesNotContain("chapter:")
                .doesNotContain("→");
    }

    @Test
    void hitCountIsOnlyRenderedWhenGreaterThanOne() {
        PxChunk chunk = chunk("de.ex.Foo", "src/Foo.java",
                Map.of("graph_node", "de.ex.Foo", "java_code_section", "classFrame"));

        assertThat(renderer.render("prjxp", chunk, 0.9, null, 1)).doesNotContain("hits:");
        assertThat(renderer.render("prjxp", chunk, 0.9, null, 3)).contains("score: 0.90\nhits: 3\n");
    }

    @Test
    void compactBlockStaysWithinBudget() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("graph_node", "de.ex.SomeClass#someMethod(java.lang.String, java.lang.Integer)");
        metadata.put("java_code_section", "method");
        metadata.put("hierarchy", "Architektur > Persistence > Transaktionen");
        metadata.put("keywords", "a, b, c, d, e, f, g, h");
        metadata.put("cluster_keywords", "x, y, z");
        metadata.put("leiden_cluster_id", "c7");
        metadata.put("semantic_cluster_id", "s14");
        metadata.put("semantic_node_id", "NODE-1");
        metadata.put("ast_neighbours", String.join(SignatureMetadata.LIST_SEPARATOR,
                "de.ex.Alpha", "de.ex.Beta", "de.ex.Gamma"));
        PxChunk chunk = chunk("de.ex.SomeClass.someMethod(int, String)",
                "src/de/ex/SomeClass.java", metadata);

        String block = renderer.render("prjxp", chunk, 0.84);

        assertThat(block).doesNotContain("semanticGraphNode")
                .doesNotContain("semantic_node_id")
                .doesNotContain("cluster_")
                .doesNotContain("neighbours");
        assertThat(block.length())
                .as("one POINTERS block must stay <= 500 chars, was %d", block.length())
                .isLessThanOrEqualTo(500);
    }

    @Test
    void twelveHitsStayWithinGrepBudget() {
        PxChunk chunk = chunk("de.ex.SomeClass#someMethod(java.lang.String, java.lang.Integer)",
                "src/de/ex/SomeClass.java", Map.of(
                        "graph_node", "de.ex.SomeClass#someMethod(java.lang.String, java.lang.Integer)",
                        "java_code_section", "method",
                        "keywords", "a, b, c, d",
                        "semantic_node_id", "NODE-1"));

        StringBuilder all = new StringBuilder();
        for (int i = 0; i < 12; i++) {
            all.append(renderer.render("prjxp", chunk, 0.84));
        }

        assertThat(all.length())
                .as("12 POINTERS hits must stay <= 6000 chars, were %d", all.length())
                .isLessThanOrEqualTo(6_000);
    }

    @Test
    void proseChunkWithGraphNodeDoesNotEmitSymbolPointers() {
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("graph_node", "sgb_2/BJNR295500003.xml#norm:BJNR295500003BJNE000926126");
        metadata.put("sgb-xml.kind", "norm");
        metadata.put("sgb-xml.enbez", "§ 7");
        metadata.put("sgb-xml.titel", "Leistungsberechtigte");
        PxChunk chunk = chunk("sgb_2/BJNR295500003.xml#norm:BJNR295500003BJNE000926126",
                "sgb_2/BJNR295500003.xml", metadata);

        String block = renderer.render("sozialrecht", chunk, 0.93, null, 1, 40, true);

        assertThat(block)
                .contains("→ readFile(\"sgb_2/BJNR295500003.xml\")")
                .contains("→ readChunks(ids=\"sgb_2/BJNR295500003.xml#norm:BJNR295500003BJNE000926126\")")
                .doesNotContain("readBySignature")
                .doesNotContain("graphNode");
    }

    @Test
    void symbolMetadataAloneIsEnoughForSymbolPointers() {
        PxChunk chunk = chunk("de.ex.Other#run()", "src/Other.java", Map.of(
                "graph_node", "de.ex.Other#run()",
                "symbol_fqn", "de.ex.Other#run",
                "symbol_name", "run"));

        String block = renderer.render("prjxp", chunk, 0.7);

        assertThat(block)
                .contains("→ readBySignature(\"run\", \"de.ex.Other\")")
                .contains("→ graphNode(\"de.ex.Other\")");
    }

    private static PxChunk chunk(String id, String file, Map<String, String> metadata) {
        return PxChunk.create(chunk -> {
            chunk.setId(id);
            chunk.setFile(file);
            if (metadata != null) {
                chunk.getMetadata().putAll(metadata);
            }
        });
    }

    // ---- P2: snippet + readChunks hint ----

    @Test
    void p2BlockAddsACollapsedSnippetAndAReadChunksHint() {
        PxChunk chunk = PxChunk.create(c -> {
            c.setId("chunk-1");
            c.setFile("src/A.java");
            c.setContent("public  class A {\n  void run() {}\n}");
        });

        String block = renderer.render("p", chunk, 0.9, null, 1, 40, true);

        assertThat(block).contains("snippet: \"public class A { void run() {} }\"");
        assertThat(block).contains("→ readChunks(ids=\"chunk-1\")");
    }

    @Test
    void p1BlockStaysFreeOfSnippetsAndReadChunksHints() {
        PxChunk chunk = PxChunk.create(c -> {
            c.setId("chunk-1");
            c.setFile("src/A.java");
            c.setContent("public class A {}");
        });

        String block = renderer.render("p", chunk, 0.9);

        assertThat(block).doesNotContain("snippet:");
        assertThat(block).doesNotContain("readChunks");
    }
}
