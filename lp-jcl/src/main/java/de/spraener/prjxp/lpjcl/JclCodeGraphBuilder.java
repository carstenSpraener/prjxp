package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.lpjcl.syntax.JclContainer;
import de.spraener.prjxp.lpjcl.syntax.JclFileModel;
import de.spraener.prjxp.lpjcl.syntax.JclSet;
import de.spraener.prjxp.lpjcl.syntax.JclStep;
import de.spraener.prjxp.lpjcl.syntax.JclStructureScanner;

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
 * Builds the raw JCL knowledge graph: job/proc containers, their steps, with {@code CONTAINS}
 * and {@code CALL} edges.
 *
 * <p>Nodes: {@code GraphNode.type(container.name, relFile, "jcl")} for jobs/procs and
 * {@code GraphNode.method(stepId, relFile, "jcl")} for steps. Edges: {@code CONTAINS}
 * (container → step) and {@code CALL} (step → {@code PGM=} target, step → {@code PROC=} target,
 * and step → a program named in the step's inline SYSIN payload via {@code RUN PROGRAM(x)} or
 * {@code ENTRY x} — the way TSO/IKJEFT01 and K2KCOBCL steps name the COBOL program they run).
 *
 * <p>Symbolic {@code &VAR} values are resolved from a literal {@code SET} in the same container
 * scope (repeated resolution up to 5 hops); an unresolved value produces no edge. The
 * {@code external} flag is {@code !containerNames.contains(target)}; the host recomputes it
 * after merging languages, so {@code EXEC PGM=TACARA} becomes internal once the COBOL pack
 * contributes node {@code TACARA}.
 *
 * <p>Edges are deduplicated on {@code (source, target, type)}; self-edges are dropped; duplicate
 * container names keep the first node (a warning is logged). The builder never throws.
 *
 * <p>The class is not thread-safe: the host calls {@link #beginRun(Path)} once,
 * {@link #process(File)} per matching file, then {@link #build()}.
 */
public class JclCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "jcl";

    private static final Logger LOG = Logger.getLogger(JclCodeGraphBuilder.class.getName());
    private static final int MAX_HOPS = 5;

    /** {@code RUN PROGRAM(x)} in a TSO/IKJEFT01 SYSTSIN payload names the COBOL program to run. */
    private static final Pattern RUN_PROGRAM = Pattern.compile(
            "(?i)\\bRUN\\s+PROGRAM\\s*\\(\\s*([A-Z0-9@#$._-]+)");
    /** {@code ENTRY x} in a K2KCOBCL LKED.SYSIN payload names the COBOL program to enter. */
    private static final Pattern ENTRY = Pattern.compile(
            "(?i)^\\s*ENTRY\\s+([A-Z0-9@#$._-]+)");

    private final JclStructureScanner scanner = new JclStructureScanner();

    private Path rootDir;
    private final Map<String, GraphNode> nodes = new LinkedHashMap<>();
    private final Set<String> containerNames = new LinkedHashSet<>();
    private final List<GraphEdge> edges = new ArrayList<>();
    private final Set<String> edgeKeys = new LinkedHashSet<>();
    /** CALL edges whose {@code external} flag is resolved in {@link #build()} (order-independent). */
    private final List<PendingCall> pendingCalls = new ArrayList<>();

    private record PendingCall(String source, String target) {
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".jcl") || name.endsWith(".prc") || name.endsWith(".proc");
    }

    @Override
    public void beginRun(Path projectRoot) {
        this.rootDir = projectRoot;
        nodes.clear();
        containerNames.clear();
        edges.clear();
        edgeKeys.clear();
        pendingCalls.clear();
    }

    @Override
    public void process(File f) {
        try {
            JclFileModel model = scanner.scan(f);
            String rel = relFile(f);
            for (JclContainer container : model.containers()) {
                processContainer(rel, container, model);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Skipping " + f + ": " + e.getMessage(), e);
        }
    }

    @Override
    public CodeGraph build() {
        // resolve the CALL edges' external flag now that every container is known
        for (PendingCall call : pendingCalls) {
            boolean external = !containerNames.contains(call.target());
            addEdge(call.source(), call.target(), EdgeType.CALL, external);
        }
        return new CodeGraph(List.copyOf(nodes.values()), List.copyOf(edges));
    }

    private void processContainer(String rel, JclContainer container, JclFileModel model) {
        String containerId = JclMemberIds.normalize(container.name());
        addNode(GraphNode.type(containerId, rel, LANGUAGE));
        if (!containerNames.add(containerId)) {
            LOG.log(Level.WARNING, "Duplicate container name " + containerId + ": first wins");
        }

        // the SET symbols scoped to this container (line within the container range), in file
        // order; a later SET with the same name overrides an earlier one
        Map<String, String> sets = new LinkedHashMap<>();
        for (JclSet set : model.sets()) {
            if (set.line() >= container.fromLine() && set.line() <= container.toLine()) {
                sets.put(set.name(), set.value());
            }
        }

        // Same disambiguation as the chunker, so a step chunk's graph_node (e.g. MYJOB.S1-2)
        // resolves to a node; without it the second same-named step would be dropped here.
        for (JclStep step : JclCodeChunker.disambiguateSteps(container.steps())) {
            String stepId = JclMemberIds.stepId(containerId, step.name());
            addNode(GraphNode.method(stepId, rel, LANGUAGE));
            addEdge(containerId, stepId, EdgeType.CONTAINS, false);

            addCallEdge(stepId, step.program(), sets);
            addCallEdge(stepId, step.proc(), sets);
            for (String sysinTarget : sysinTargets(step, model.rawLines())) {
                addCallEdge(stepId, sysinTarget, sets);
            }
        }
    }

    /**
     * The program names a step's inline SYSIN payload refers to: {@code RUN PROGRAM(x)} (TSO /
     * IKJEFT01) and {@code ENTRY x} (K2KCOBCL). Only the payload lines (those not starting with
     * {@code //}) are scanned, so JCL statements and comments never contribute a target.
     */
    private List<String> sysinTargets(JclStep step, String[] rawLines) {
        List<String> targets = new ArrayList<>();
        for (int i = step.fromLine(); i <= step.toLine() && i < rawLines.length; i++) {
            String line = rawLines[i];
            if (line.startsWith("//")) {
                continue;
            }
            Matcher run = RUN_PROGRAM.matcher(line);
            if (run.find()) {
                targets.add(run.group(1));
            }
            Matcher entry = ENTRY.matcher(line);
            if (entry.find()) {
                targets.add(entry.group(1));
            }
        }
        return targets;
    }

    private void addCallEdge(String stepId, String rawTarget, Map<String, String> sets) {
        if (rawTarget == null || rawTarget.isEmpty()) {
            return;
        }
        String resolved = resolve(rawTarget, sets, MAX_HOPS);
        if (resolved == null) {
            return; // unresolved symbolic: no edge
        }
        String target = JclMemberIds.normalize(resolved);
        if (target.isEmpty()) {
            return;
        }
        pendingCalls.add(new PendingCall(stepId, target)); // external resolved in build()
    }

    /**
     * Resolves a (possibly symbolic) value: a literal is returned as-is; a {@code &VAR} is
     * resolved from the container's {@code SET} symbols, recursively up to {@code hops} times.
     * Returns {@code null} when the value cannot be resolved to a literal.
     */
    private String resolve(String value, Map<String, String> sets, int hops) {
        if (value == null || hops < 0) {
            return null;
        }
        String v = value.trim();
        if (!v.startsWith("&")) {
            return v; // literal
        }
        String symbol = v.substring(1);
        String resolved = sets.get(symbol.toUpperCase(Locale.ROOT));
        if (resolved == null) {
            return null; // no SET for this symbol: unresolved
        }
        return resolve(resolved, sets, hops - 1);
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
