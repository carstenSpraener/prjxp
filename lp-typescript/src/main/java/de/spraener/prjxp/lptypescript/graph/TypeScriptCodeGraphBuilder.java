package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptImport;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMemberIds;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Builds the TypeScript code knowledge graph. Consumes the shared Phase-01
 * {@link TypeScriptStructureScanner} model; node ids are the model's ids verbatim
 * ({@code type.id()}/{@code member.id()}/{@code function.id()}) — byte-identical to the
 * chunker's chunk ids, never reassembled here.
 * <p>
 * Emits type/member/function nodes plus {@code CONTAINS} edges (type → member, synthetic
 * module → top-level function), the Phase-03 structural edges {@code EXTENDS},
 * {@code IMPLEMENTS}, {@code FIELD}, {@code PARAM}, {@code RETURN} and {@code GENERIC_ARG},
 * and, from Phase 04 on, {@code CALL} edges (no {@code IMPORT} edge). No rating
 * ({@code clusterId == null}, {@code weight == 0.0}).
 * <p>
 * Not thread-safe: one run at a time.
 */
public class TypeScriptCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "typescript";

    private static final Logger log = Logger.getLogger(TypeScriptCodeGraphBuilder.class.getName());

    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    private Path rootDir;
    private final List<TypeScriptSourceFile> sources = new ArrayList<>();

    @Override
    public boolean matches(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".ts");
    }

    @Override
    public void beginRun(Path projectRoot) {
        sources.clear();
        this.rootDir = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
    }

    @Override
    public void process(File f) {
        try {
            List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
            String moduleName = TypeScriptMemberIds.moduleName(f);
            TypeScriptFileModel model = scanner.scan(moduleName, f.getName(), lines);
            sources.add(new TypeScriptSourceFile(model, relFile(f)));
        } catch (Exception e) {
            log.fine("Skipping file for code graph " + f.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    /**
     * Pure and idempotent: builds the graph from the accumulated sources without
     * mutating run state; calling it twice yields equal graphs.
     */
    @Override
    public CodeGraph build() {
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(sources);

        List<GraphNode> nodes = new ArrayList<>();
        for (TypeScriptTypeEntry t : index.types()) {
            nodes.add(GraphNode.type(t.type().id(), t.relFile(), LANGUAGE));
        }
        for (TypeScriptMemberEntry m : index.members()) {
            nodes.add(GraphNode.method(m.nodeId(), m.relFile(), LANGUAGE));
        }
        for (TypeScriptFunctionEntry f : index.functions()) {
            nodes.add(GraphNode.method(f.function().id(), f.relFile(), LANGUAGE));
        }
        // Synthetic module node (id == moduleName, isMethod == false): only for sources
        // with top-level functions — it is the container of the module → function edges.
        for (TypeScriptSourceFile src : index.sources()) {
            if (!src.model().functions().isEmpty()) {
                nodes.add(GraphNode.type(src.model().moduleName(), src.relFile(), LANGUAGE));
            }
        }

        List<GraphEdge> edges = new ArrayList<>();
        for (TypeScriptMemberEntry m : index.members()) {
            edges.add(new GraphEdge(m.typeId(), m.nodeId(), EdgeType.CONTAINS, false));
        }
        for (TypeScriptSourceFile src : index.sources()) {
            if (!src.model().functions().isEmpty()) {
                for (TypeScriptFunction fn : src.model().functions()) {
                    edges.add(new GraphEdge(src.model().moduleName(), fn.id(), EdgeType.CONTAINS, false));
                }
            }
        }
        // Phase 03: structural edges (EXTENDS, IMPLEMENTS, FIELD, PARAM, RETURN, GENERIC_ARG)
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(sources, allImports());
        TypeScriptTypeResolver typeResolver = new TypeScriptTypeResolver(index, importIndex);
        edges.addAll(new TypeScriptEdgeResolver(index, typeResolver).resolve());
        // Phase 04: CALL edges (member → member, or member → type for a constructor)
        edges.addAll(new TypeScriptCallResolver(index, typeResolver, importIndex).resolve());
        edges = dedupeAndSort(edges);

        if (nodes.isEmpty() && edges.isEmpty()) {
            return CodeGraph.empty();
        }
        return new CodeGraph(List.copyOf(nodes), edges);
    }

    /**
     * All imports of the run's sources, re-attached to their project-relative file: the
     * shared scanner parses imports without knowing the {@code relFile} (it is {@code null}
     * in the models).
     */
    private List<TypeScriptImport> allImports() {
        List<TypeScriptImport> all = new ArrayList<>();
        for (TypeScriptSourceFile src : sources) {
            for (TypeScriptImport imp : src.model().imports()) {
                all.add(new TypeScriptImport(src.relFile(), imp.modulePath(), imp.defaultLocal(),
                        imp.namespaceLocal(), imp.namedLocalToImported(), imp.typeOnly()));
            }
        }
        return all;
    }

    /** Deduplicates by (type, source, target) and sorts by (type, source, target). */
    private static List<GraphEdge> dedupeAndSort(List<GraphEdge> edges) {
        Set<String> seen = new HashSet<>();
        List<GraphEdge> result = new ArrayList<>();
        for (GraphEdge e : edges) {
            if (seen.add(e.type().name() + '\u0000' + e.source() + '\u0000' + e.target())) {
                result.add(e);
            }
        }
        result.sort(Comparator.comparing(GraphEdge::type)
                .thenComparing(GraphEdge::source)
                .thenComparing(GraphEdge::target));
        return result;
    }

    /**
     * The project-relative path with {@code /} separators; the absolute path when the
     * file is outside the project root (or no root was given).
     */
    private String relFile(File f) {
        Path abs = f.toPath().toAbsolutePath().normalize();
        if (rootDir != null && abs.startsWith(rootDir)) {
            return rootDir.relativize(abs).toString().replace(File.separatorChar, '/');
        }
        return abs.toString().replace(File.separatorChar, '/');
    }
}
