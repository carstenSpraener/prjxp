package de.spraener.prjxp.lpvisualbasic.graph;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;
import java.util.stream.Stream;

/**
 * Builds the code knowledge graph of a Visual Basic project: one node per type and per member
 * (ids byte-identical to the chunker), a {@code CONTAINS} edge per member, and the resolved
 * structural edges ({@code EXTENDS}, {@code IMPLEMENTS}, {@code FIELD}, {@code PARAM},
 * {@code RETURN}) — only references to in-project types, never guessed ones.
 *
 * <p>The builder is order-independent and deterministic: the same input set in any
 * {@link #process} order yields an equal {@link CodeGraph}, and repeated {@link #build()} calls
 * return an equal graph. {@code Partial Class} declarations spread over several files are merged
 * into a single type node.
 */
public class VisualBasicCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "visualbasic";

    private static final Set<String> SUPPORTED_ENDINGS = Set.of("vb", "bas", "cls", "frm");
    private static final int VBPROJ_MAX_DEPTH = 3;
    private static final Logger log = Logger.getLogger(VisualBasicCodeGraphBuilder.class.getName());

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    private Path projectRoot;
    private VisualBasicProjectHints hints = VisualBasicProjectHints.empty();
    private final List<VisualBasicFileModel> models = new ArrayList<>();
    private final List<String> relFiles = new ArrayList<>();

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot >= 0 && SUPPORTED_ENDINGS.contains(name.substring(dot + 1));
    }

    @Override
    public void beginRun(Path root) {
        this.projectRoot = root;
        this.models.clear();
        this.relFiles.clear();
        this.hints = discoverHints(root);
    }

    @Override
    public void process(File f) {
        try {
            VisualBasicFileModel model = scanner.scan(f);
            models.add(model);
            relFiles.add(relativeFile(f));
        } catch (Exception e) {
            log.warning("Skipping " + f.getAbsolutePath() + " during graph build: " + e.getMessage());
        }
    }

    @Override
    public CodeGraph build() {
        VisualBasicSymbolIndex index = VisualBasicSymbolIndex.of(models, relFiles, hints);

        List<GraphNode> nodes = new ArrayList<>();
        for (VisualBasicTypeEntry typeEntry : index.types()) {
            nodes.add(GraphNode.type(typeEntry.type().id(), typeEntry.relFile(), LANGUAGE));
        }
        for (VisualBasicMemberEntry memberEntry : index.members()) {
            nodes.add(GraphNode.method(memberEntry.nodeId(), memberEntry.relFile(), LANGUAGE));
        }

        List<GraphEdge> edges = new ArrayList<>();
        for (VisualBasicMemberEntry memberEntry : index.members()) {
            edges.add(new GraphEdge(memberEntry.typeId(), memberEntry.nodeId(), EdgeType.CONTAINS, false));
        }
        VisualBasicTypeResolver typeResolver = new VisualBasicTypeResolver(index);
        List<GraphEdge> structural = new VisualBasicEdgeResolver(index, typeResolver).resolve();
        edges.addAll(structural);
        edges.addAll(new VisualBasicCallResolver(index, typeResolver).resolve());

        // deterministic, deduplicated edge list (CONTAINS and the structural edges are kept)
        edges = dedupeAndSort(edges);

        if (nodes.isEmpty() && edges.isEmpty()) {
            return CodeGraph.empty();
        }
        return new CodeGraph(nodes, edges);
    }

    /**
     * De-duplicates the edges by {@code (type, source, target)} and sorts them by the same key,
     * so repeated {@link #build()} calls and any {@code process} order yield an equal list.
     */
    private List<GraphEdge> dedupeAndSort(List<GraphEdge> edges) {
        Set<GraphEdge> unique = new LinkedHashSet<>(edges);
        List<GraphEdge> sorted = new ArrayList<>(unique);
        sorted.sort(Comparator.comparing(GraphEdge::type)
                .thenComparing(GraphEdge::source)
                .thenComparing(GraphEdge::target));
        return sorted;
    }

    /**
     * The project-relative path of the file with {@code /} separators; falls back to the absolute
     * path when the file cannot be relativized against the project root.
     */
    private String relativeFile(File f) {
        if (projectRoot == null) {
            return f.getAbsolutePath();
        }
        try {
            return projectRoot.relativize(f.getAbsoluteFile().toPath()).toString().replace('\\', '/');
        } catch (IllegalArgumentException e) {
            return f.getAbsolutePath();
        }
    }

    /** Reads the advisory {@code *.vbproj} hints; a missing project file is not an error. */
    private VisualBasicProjectHints discoverHints(Path root) {
        if (root == null) {
            return VisualBasicProjectHints.empty();
        }
        return findVbproj(root, VBPROJ_MAX_DEPTH)
                .map(VisualBasicProjectHints::parse)
                .orElse(VisualBasicProjectHints.empty());
    }

    /**
     * Recursively looks for {@code *.vbproj} files below {@code dir} (max {@code depth} levels);
     * the first hit by sorted path wins.
     */
    private Optional<Path> findVbproj(Path dir, int depth) {
        List<Path> candidates = new ArrayList<>();
        collectVbproj(dir, depth, candidates);
        candidates.sort(Comparator.comparing(p -> p.toString().replace('\\', '/')));
        return candidates.isEmpty() ? Optional.empty() : Optional.of(candidates.get(0));
    }

    private void collectVbproj(Path dir, int depth, List<Path> candidates) {
        if (depth < 0 || !Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> children = Files.list(dir)) {
            for (Path child : children.toList()) {
                if (Files.isDirectory(child)) {
                    collectVbproj(child, depth - 1, candidates);
                } else if (child.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".vbproj")) {
                    candidates.add(child);
                }
            }
        } catch (IOException e) {
            log.fine("Could not list " + dir + ": " + e.getMessage());
        }
    }
}
