package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.lppl1.syntax.PliFileModel;
import de.spraener.prjxp.lppl1.syntax.PliInclude;
import de.spraener.prjxp.lppl1.syntax.PliProcedure;
import de.spraener.prjxp.lppl1.syntax.PliSource;
import de.spraener.prjxp.lppl1.syntax.PliSourceReader;
import de.spraener.prjxp.lppl1.syntax.PliStatement;
import de.spraener.prjxp.lppl1.syntax.PliStructureScanner;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Builds the raw PL/I knowledge graph: top-level procedures (type nodes), nested procedures
 * (method nodes) with {@code CONTAINS} edges, {@code CALL} edges and {@code IMPORT} edges for
 * {@code %INCLUDE}/{@code EXEC SQL INCLUDE}.
 *
 * <p>Resolution is static and precision-first: a {@code CALL} to a name with exactly one
 * candidate resolves internally; a name with several candidates (a duplicate simple name)
 * yields <em>no</em> edge (picking one of several would be a guess); an unknown name is emitted
 * as an external {@code CALL} (the host may resolve it to a COBOL program or another module).
 * An include is internal when its member matches a known file base, external otherwise.
 *
 * <p>The host weights and merges the raw graph; this builder returns unrated nodes. The class
 * is not thread-safe: the host calls {@link #beginRun(Path)} once, {@link #process(File)} per
 * matching file, then {@link #build()}.
 */
public class PliCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "pli";

    private static final Logger LOG = Logger.getLogger(PliCodeGraphBuilder.class.getName());

    /** A {@code CALL} of a name followed by {@code (} (a call with arguments) or {@code ;}. */
    private static final Pattern CALL = Pattern.compile(
            "\\bCALL\\s+([A-Z0-9@#$_]+)\\s*[;(]", Pattern.CASE_INSENSITIVE);

    private final PliSourceReader reader = new PliSourceReader();
    private final PliStructureScanner scanner = new PliStructureScanner();

    private Path rootDir;
    private final Map<String, GraphNode> nodes = new LinkedHashMap<>();
    private final Map<String, Set<String>> procedureIdsBySimpleName = new LinkedHashMap<>();
    private final Set<String> fileBases = new LinkedHashSet<>();
    private final List<RawCall> rawCalls = new ArrayList<>();
    private final List<RawInclude> rawIncludes = new ArrayList<>();
    private final List<GraphEdge> edges = new ArrayList<>();
    private final Set<String> edgeKeys = new LinkedHashSet<>();

    private record RawCall(String sourceId, String targetText, int line) {
    }

    private record RawInclude(String sourceId, String member) {
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".pli") || name.endsWith(".pl1");
    }

    @Override
    public void beginRun(Path projectRoot) {
        this.rootDir = projectRoot;
        nodes.clear();
        procedureIdsBySimpleName.clear();
        fileBases.clear();
        rawCalls.clear();
        rawIncludes.clear();
        edges.clear();
        edgeKeys.clear();
    }

    @Override
    public void process(File f) {
        try {
            PliSource source = reader.read(f);
            PliFileModel model = scanner.scan(f);
            String rel = relFile(f);
            fileBases.add(PliMemberIds.fileBase(f));

            List<PliProcedure> all = new ArrayList<>();
            collectProcedures(model.procedures(), all);

            for (PliProcedure proc : all) {
                String id = proc.qualifiedName();
                GraphNode node = proc.parent() == null
                        ? GraphNode.type(id, rel, LANGUAGE)
                        : GraphNode.method(id, rel, LANGUAGE);
                addNode(node);
                procedureIdsBySimpleName
                        .computeIfAbsent(proc.name(), k -> new LinkedHashSet<>())
                        .add(id);
                if (proc.parent() != null) {
                    addEdge(proc.parent(), id, EdgeType.CONTAINS, false);
                }
            }

            for (PliStatement s : source.statements()) {
                Matcher m = CALL.matcher(s.text());
                while (m.find()) {
                    String sourceId = sourceProcedure(all, s.fromLine(), model);
                    if (sourceId != null) {
                        rawCalls.add(new RawCall(sourceId, m.group(1), s.fromLine()));
                    }
                }
            }
            for (PliInclude inc : model.includes()) {
                String sourceId = sourceProcedure(all, inc.line(), model);
                if (sourceId != null) {
                    rawIncludes.add(new RawInclude(sourceId, inc.member()));
                }
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Skipping " + f + ": " + e.getMessage(), e);
        }
    }

    @Override
    public CodeGraph build() {
        for (RawCall raw : rawCalls) {
            String target = PliMemberIds.normalize(raw.targetText());
            if (target.isEmpty()) {
                continue;
            }
            Set<String> candidates = procedureIdsBySimpleName.get(target);
            if (candidates == null || candidates.isEmpty()) {
                addEdge(raw.sourceId(), target, EdgeType.CALL, true); // unknown → external
            } else if (candidates.size() == 1) {
                addEdge(raw.sourceId(), candidates.iterator().next(), EdgeType.CALL, false);
            }
            // more than one candidate: ambiguous → no edge (never guess)
        }
        for (RawInclude raw : rawIncludes) {
            String target = PliMemberIds.normalize(raw.member());
            if (target.isEmpty()) {
                continue;
            }
            boolean external = !fileBases.contains(target);
            addEdge(raw.sourceId(), target, EdgeType.IMPORT, external);
        }
        return new CodeGraph(List.copyOf(nodes.values()), List.copyOf(edges));
    }

    // ------------------------------------------------------------------ helpers

    private static void collectProcedures(List<PliProcedure> procs, List<PliProcedure> out) {
        for (PliProcedure p : procs) {
            out.add(p);
            collectProcedures(p.procedures(), out);
        }
    }

    /**
     * The innermost procedure containing {@code line} (smallest range wins), else the file's
     * first procedure, else {@code null} (no edge).
     */
    private static String sourceProcedure(List<PliProcedure> all, int line, PliFileModel model) {
        PliProcedure best = null;
        for (PliProcedure p : all) {
            if (p.fromLine() <= line && line <= p.toLine()) {
                if (best == null || (p.toLine() - p.fromLine()) < (best.toLine() - best.fromLine())) {
                    best = p;
                }
            }
        }
        if (best != null) {
            return best.qualifiedName();
        }
        return model.procedures().isEmpty() ? null : model.procedures().get(0).qualifiedName();
    }

    private String relFile(File f) {
        Path abs = f.getAbsoluteFile().toPath().normalize();
        if (rootDir != null) {
            Path root = rootDir.toAbsolutePath().normalize();
            if (abs.startsWith(root)) {
                return root.relativize(abs).toString().replace('\\', '/');
            }
        }
        return abs.toString().replace('\\', '/');
    }

    private void addNode(GraphNode node) {
        if (nodes.containsKey(node.id())) {
            LOG.log(Level.WARNING, "Duplicate node id " + node.id() + ": keeping first");
            return;
        }
        nodes.put(node.id(), node);
    }

    private void addEdge(String source, String target, EdgeType type, boolean external) {
        if (source.equals(target)) {
            return; // drop self-edges
        }
        String key = source + '\u0000' + target + '\u0000' + type;
        if (!edgeKeys.add(key)) {
            return; // dedupe (source, target, type); keep the first edge
        }
        edges.add(new GraphEdge(source, target, type, external));
    }
}
