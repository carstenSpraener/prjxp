package de.spraener.prjxp.chuno.code;

import de.spraener.prjxp.chuno.veto.VetoRegistry;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.GraphWeighter;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import lombok.RequiredArgsConstructor;
import lombok.extern.java.Log;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Host driver for the code knowledge graph.
 *
 * <p>Drives the {@link CodeGraphBuilder} of <em>every</em> language pack generically with a
 * single file walk, weights each language's graph with the shared {@link GraphWeighter}, and
 * merges the per-language graphs into one project graph. When more than one language
 * contributes a non-empty graph, cluster ids are prefixed with the language
 * (e.g. {@code java:c0}) so communities stay unambiguous; a single-language project keeps
 * its cluster ids unprefixed. A broken builder never aborts the run — it is skipped with a
 * warning so the remaining languages still produce a graph.
 *
 * <p>Not yet wired into {@code ChunkProcess} (that happens in a later phase); this class is
 * a standalone Spring bean.
 */
@Component
@RequiredArgsConstructor
@Log
public class CodeGraphCoordinator {

    private final LanguagePackRegistry languagePackRegistry;
    private final VetoRegistry vetoRegistry;
    private final GraphWeighter graphWeighter;

    private Map<String, CodeGraphBuilder> buildersByLanguage = Map.of();
    private CodeGraph weighted = CodeGraph.empty();

    /** Startet den Graph-Lauf für das Projekt (Batch-Reindex). */
    public void beginRun(ProjectDefinition pd) {
        clear();

        Map<String, CodeGraphBuilder> builders = collectBuilders();
        this.buildersByLanguage = builders;
        if (builders.isEmpty()) {
            return;
        }

        Path root = resolveRoot(pd);

        for (CodeGraphBuilder builder : builders.values()) {
            try {
                builder.beginRun(root);
            } catch (Throwable t) {
                log.warning("Code-graph beginRun failed for a builder: " + t);
            }
        }

        walkAndProcess(root, pd, builders);

        Map<String, CodeGraph> weightedByLanguage = buildAndWeight(builders);

        boolean prefix = weightedByLanguage.size() > 1;
        Map<String, GraphNode> nodeById = new LinkedHashMap<>();
        Map<String, GraphEdge> edgesByKey = new LinkedHashMap<>();

        for (Map.Entry<String, CodeGraph> entry : weightedByLanguage.entrySet()) {
            String language = entry.getKey();
            for (GraphNode node : entry.getValue().nodes()) {
                GraphNode rated = prefix && node.clusterId() != null
                        ? node.withRating(language + ":" + node.clusterId(), node.weight())
                        : node;
                if (nodeById.putIfAbsent(rated.id(), rated) != null) {
                    log.warning("Duplicate code-graph node id '" + rated.id() + "' — keeping first");
                }
            }
            for (GraphEdge edge : entry.getValue().edges()) {
                edgesByKey.putIfAbsent(edgeKey(edge), edge);
            }
        }

        // `external` is recomputed only after the node merge, so an edge whose target is
        // declared by another language's graph is internal, not external.
        List<GraphEdge> mergedEdges = new ArrayList<>();
        for (GraphEdge edge : edgesByKey.values()) {
            boolean external = !nodeById.containsKey(edge.target());
            mergedEdges.add(new GraphEdge(edge.source(), edge.target(), edge.type(), external));
        }

        this.weighted = new CodeGraph(List.copyOf(nodeById.values()), List.copyOf(mergedEdges));
    }

    /** The weighted project graph, or empty when no nodes were produced. */
    public Optional<CodeGraph> weightedGraph() {
        return weighted.nodes().isEmpty() ? Optional.empty() : Optional.of(weighted);
    }

    /** All weighted nodes indexed by id (empty before {@link #beginRun}). */
    public Map<String, GraphNode> nodeById() {
        return weighted.nodeById();
    }

    /** The weighted node with the given id, if present. */
    public Optional<GraphNode> node(String id) {
        return Optional.ofNullable(weighted.nodeById().get(id));
    }

    /** Resets the coordinator to its pre-run state. */
    public void clear() {
        buildersByLanguage = Map.of();
        weighted = CodeGraph.empty();
    }

    // ------------------------------------------------------------------
    // Internals
    // ------------------------------------------------------------------

    /**
     * Collects one builder per language from the registry. The registry may hold several
     * halves of the same language (chunker half + retriever half); only the first one that
     * actually provides a {@link CodeGraphBuilder} wins. A pack whose {@code codeGraph()}
     * throws is skipped with a warning instead of aborting the run.
     */
    private Map<String, CodeGraphBuilder> collectBuilders() {
        Map<String, CodeGraphBuilder> builders = new LinkedHashMap<>();
        for (LanguagePack pack : languagePackRegistry.all()) {
            try {
                pack.codeGraph().ifPresent(builder ->
                        builders.putIfAbsent(pack.language().toLowerCase(Locale.ROOT), builder));
            } catch (Throwable t) {
                log.warning("Skipping LanguagePack '" + pack.language() + "': codeGraph() failed (" + t + ")");
            }
        }
        return builders;
    }

    private static Path resolveRoot(ProjectDefinition pd) {
        String dir = pd.getRootDir() == null || pd.getRootDir().isBlank() ? "." : pd.getRootDir();
        return Path.of(dir).toAbsolutePath().normalize();
    }

    /**
     * The single file walk: every regular, non-vetoed file (sorted for determinism) is
     * dispatched to all builders whose {@link CodeGraphBuilder#matches} accepts it. A
     * builder that throws on one file is logged and skipped for that file only.
     */
    private void walkAndProcess(Path root, ProjectDefinition pd, Map<String, CodeGraphBuilder> builders) {
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .filter(path -> !vetoRegistry.shouldVeto(path, pd))
                    .sorted()
                    .forEach(path -> {
                        File file = path.toFile();
                        for (CodeGraphBuilder builder : builders.values()) {
                            if (builder.matches(file)) {
                                try {
                                    builder.process(file);
                                } catch (Throwable t) {
                                    log.warning("Code-graph process failed for '" + file + "': " + t);
                                }
                            }
                        }
                    });
        } catch (IOException e) {
            log.warning("Code-graph walk of '" + root + "' failed: " + e);
        }
    }

    /**
     * Finalizes each builder and weights its graph with the shared {@link GraphWeighter}.
     * Builders that throw or produce an empty graph are skipped, so only non-empty,
     * weighted graphs participate in the merge.
     */
    private Map<String, CodeGraph> buildAndWeight(Map<String, CodeGraphBuilder> builders) {
        Map<String, CodeGraph> weightedByLanguage = new LinkedHashMap<>();
        for (Map.Entry<String, CodeGraphBuilder> entry : builders.entrySet()) {
            CodeGraph raw;
            try {
                raw = entry.getValue().build();
            } catch (Throwable t) {
                log.warning("Code-graph build failed for language '" + entry.getKey() + "': " + t);
                continue;
            }
            if (raw == null || raw.nodes().isEmpty()) {
                continue;
            }
            weightedByLanguage.put(entry.getKey(), graphWeighter.apply(raw));
        }
        return weightedByLanguage;
    }

    private static String edgeKey(GraphEdge edge) {
        return edge.source() + "\u0000" + edge.target() + "\u0000" + edge.type();
    }
}
