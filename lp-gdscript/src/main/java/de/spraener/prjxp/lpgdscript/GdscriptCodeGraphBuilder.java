package de.spraener.prjxp.lpgdscript;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.logging.Logger;

/**
 * Builds the GDScript code knowledge graph. Hand-written (no parser): consumes the shared
 * {@link GdscriptFileModel} and emits type + method nodes with ids byte-identical to the
 * chunker's (via {@link GdscriptMemberIds}). Two-pass: {@link #process} accumulates a
 * project-wide symbol index; {@link #build} resolves edges against it (Phases 04–05).
 * Not thread-safe: one run at a time.
 */
public class GdscriptCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "gdscript";
    private static final Logger log = Logger.getLogger(GdscriptCodeGraphBuilder.class.getName());

    private final GdscriptStructureScanner scanner = new GdscriptStructureScanner();

    private final List<GraphNode> nodes = new ArrayList<>();
    // Symbol index (run-wide), accumulated in process(), resolved in build().
    private final Map<String, Set<String>> simpleNameToBaseIds = new LinkedHashMap<>();
    private final Set<String> declaredBaseIds = new LinkedHashSet<>();
    private final Map<String, String> pathToBaseId = new LinkedHashMap<>();   // project-rel path -> baseId
    private final Map<String, Map<String, List<CallTarget>>> methodIndex = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> fieldTypes = new LinkedHashMap<>();
    private final Map<String, String> firstBaseRaw = new LinkedHashMap<>();
    private final Map<String, String> autoloadPaths = new LinkedHashMap<>();   // autoload name -> res:// path

    // Phase 04: structural edges. CONTAINS targets are final (added to {@link #edges});
    // the other four types are collected raw and resolved against the complete index in build().
    private final List<GraphEdge> edges = new ArrayList<>();
    private final List<RawEdge> rawEdges = new ArrayList<>();

    // Phase 05: CALL edges. Collected raw per func body in process(), resolved in build().
    private final List<RawCall> rawCalls = new ArrayList<>();
    private final Set<String> enabledAutoloads = new LinkedHashSet<>();   // autoload names with a leading '*'
    private final Map<String, String> autoloadBaseIds = new LinkedHashMap<>();  // autoload name -> baseId (build-time)

    // Phase 07: deduped unresolved-reference warnings (key = file + '\u0000' + reference).
    private final Map<String, Boolean> warned = new LinkedHashMap<>();

    private Path rootDir;

    private record CallTarget(String id, int arity) {}

    /** A not-yet-resolved structural edge; {@code rawTarget} is the raw type/path text from the source file. */
    private record RawEdge(String source, String rawTarget, EdgeType type, String relFile) {}

    /**
     * A not-yet-resolved method call. {@code container} is the baseId of the declaring type
     * (needed for stage 1 at build time); {@code receiver} is {@code null}/{@code self}/{@code super},
     * a type text (stage 2), an autoload name (stage 4) or a {@code X}/{@code preload("…")}
     * expression (stage 3, {@code constructor}).
     */
    private record RawCall(String source, String container, String receiver, String name, int arity, boolean constructor, String relFile) {}

    /** A call shape recognized on a body line by {@link #findCallShapes}. */
    record CallShape(String receiver, String name, int arity, boolean constructor) {}

    /** A func parameter: name + declared type text (null when untyped). */
    private record ParamType(String name, String type) {}

    @Override
    public boolean matches(File f) {
        return f.getName().endsWith(".gd");
    }

    @Override
    public void beginRun(Path projectRoot) {
        nodes.clear();
        simpleNameToBaseIds.clear();
        declaredBaseIds.clear();
        pathToBaseId.clear();
        methodIndex.clear();
        fieldTypes.clear();
        firstBaseRaw.clear();
        autoloadPaths.clear();
        edges.clear();
        rawEdges.clear();
        rawCalls.clear();
        enabledAutoloads.clear();
        autoloadBaseIds.clear();
        warned.clear();
        this.rootDir = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
        readAutoloads();
    }

    @Override
    public void process(File f) {
        try {
            GdscriptFileModel model = scanner.scan(f);
            String relFile = relFile(f);
            register(model, relFile);
        } catch (Exception e) {
            log.warning("Could not process file for code graph " + f.getAbsolutePath() + ": " + e.getMessage());
        }
    }

    @Override
    public CodeGraph build() {
        Map<String, GraphNode> byId = new LinkedHashMap<>();
        for (GraphNode n : nodes) {
            byId.putIfAbsent(n.id(), n);
        }
        // Phase 04: structural edges. CONTAINS targets are final; the raw edges are resolved
        // against the now-complete index (process() ran for every file first).
        List<GraphEdge> result = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (GraphEdge e : edges) {
            if (seen.add(edgeKey(e.source(), e.target(), e.type()))) {
                result.add(e);
            }
        }
        for (RawEdge re : rawEdges) {
            String target = resolve(re);
            if (target == null || target.isBlank()) {
                if (isPlausiblyInProjectEdge(re)) {
                    warnUnresolved(re.relFile(), re.rawTarget());
                }
                continue; // Engine type / unknown / ambiguous / non-.gd -> no edge (precision-first)
            }
            String key = edgeKey(re.source(), target, re.type());
            if (seen.add(key)) {
                result.add(new GraphEdge(re.source(), target, re.type(), !byId.containsKey(target)));
            }
        }
        // Phase 05: CALL edges. Autoload singletons resolve only when their .gd file is part of the run.
        autoloadBaseIds.clear();
        for (Map.Entry<String, String> e : autoloadPaths.entrySet()) {
            if (!enabledAutoloads.contains(e.getKey())) continue;
            String p = e.getValue();
            if (p.startsWith("res://")) p = p.substring("res://".length());
            String baseId = pathToBaseId.get(p);
            if (baseId != null) {
                autoloadBaseIds.put(e.getKey(), baseId);
            }
        }
        for (RawCall rc : rawCalls) {
            String target = resolveCall(rc);
            if (target == null || target.isBlank()) {
                if (isPlausiblyInProjectCall(rc)) {
                    warnUnresolved(rc.relFile(), rc.receiver() + "." + rc.name());
                }
                continue; // Engine type / unknown / ambiguous / untyped -> no edge (precision-first)
            }
            String key = edgeKey(rc.source(), target, EdgeType.CALL);
            if (seen.add(key)) {
                result.add(new GraphEdge(rc.source(), target, EdgeType.CALL, !byId.containsKey(target)));
            }
        }
        return new CodeGraph(List.copyOf(byId.values()), List.copyOf(result));
    }

    /** Package-visible: the parsed {@code project.godot} autoloads (name → res:// path). */
    Map<String, String> autoloads() {
        return Collections.unmodifiableMap(autoloadPaths);
    }

    // ------------------------------------------------------------------
    // Registration (process)
    // ------------------------------------------------------------------

    private void register(GdscriptFileModel model, String relFile) {
        String baseId = GdscriptMemberIds.rebaseBaseId(
                GdscriptMemberIds.baseId(model.className, model.fileBaseName),
                model.fileBaseName, relFile);
        register(model, baseId, relFile);
    }

    private void register(GdscriptFileModel model, String baseId, String relFile) {
        registerType(model, baseId, relFile);
        // Inner classes: baseId = <outer baseId>.<InnerName> (never rebased — qualified).
        for (GdscriptFileModel.InnerClass inner : model.innerClasses) {
            register(inner.body(), baseId + "." + inner.name(), relFile);
        }
    }

    private void registerType(GdscriptFileModel model, String baseId, String relFile) {
        declaredBaseIds.add(baseId);
        simpleNameToBaseIds.computeIfAbsent(simpleName(baseId), k -> new LinkedHashSet<>()).add(baseId);
        if (model.className != null && !model.className.isBlank()) {
            simpleNameToBaseIds.computeIfAbsent(model.className, k -> new LinkedHashSet<>()).add(baseId);
        }
        pathToBaseId.putIfAbsent(relFile, baseId);
        if (model.extendsRaw != null) {
            firstBaseRaw.put(baseId, model.extendsRaw);
        }
        nodes.add(GraphNode.type(GdscriptMemberIds.typeId(baseId), relFile, LANGUAGE));
        for (GdscriptFileModel.Func func : model.funcs) {
            String id = GdscriptMemberIds.funcId(baseId, func.name(), GdscriptMemberIds.paramText(func.signatureText()));
            nodes.add(GraphNode.method(id, relFile, LANGUAGE));
            int arity = countParams(func.signatureText());
            methodIndex.computeIfAbsent(baseId, k -> new LinkedHashMap<>())
                    .computeIfAbsent(func.name(), k -> new ArrayList<>())
                    .add(new CallTarget(id, arity));
            // Phase 05: collect the raw calls of the func body (resolved in build()).
            collectCalls(id, baseId, model, func, relFile);
        }
        for (GdscriptFileModel.Field field : model.fields) {
            if (field.typeText() != null) {
                fieldTypes.computeIfAbsent(baseId, k -> new LinkedHashMap<>()).put(field.name(), field.typeText());
            }
        }
        // CONTAINS: type -> each method (structural, navigable). Final target, no resolution.
        for (GdscriptFileModel.Func func : model.funcs) {
            String mid = GdscriptMemberIds.funcId(baseId, func.name(), GdscriptMemberIds.paramText(func.signatureText()));
            edges.add(new GraphEdge(baseId, mid, EdgeType.CONTAINS, false));
        }
        // EXTENDS: all 3 forms, in-project only (resolved in build()).
        if (model.extendsRaw != null) {
            rawEdges.add(new RawEdge(baseId, model.extendsRaw, EdgeType.EXTENDS, relFile));
        }
        // IMPORT: preload/load with a static .gd path, in-project only.
        for (GdscriptFileModel.Import imp : model.imports) {
            rawEdges.add(new RawEdge(baseId, imp.path(), EdgeType.IMPORT, relFile));
        }
        // FIELD: field type annotations on in-project types.
        for (GdscriptFileModel.Field field : model.fields) {
            if (field.typeText() != null) {
                rawEdges.add(new RawEdge(baseId, field.typeText(), EdgeType.FIELD, relFile));
            }
        }
        // PARAM + RETURN: per-func type annotations on in-project types.
        for (GdscriptFileModel.Func func : model.funcs) {
            String mid = GdscriptMemberIds.funcId(baseId, func.name(), GdscriptMemberIds.paramText(func.signatureText()));
            for (String ptype : paramTypes(func.signatureText())) {
                rawEdges.add(new RawEdge(mid, ptype, EdgeType.PARAM, relFile));
            }
            String rtype = returnType(func.signatureText());
            if (rtype != null) {
                rawEdges.add(new RawEdge(mid, rtype, EdgeType.RETURN, relFile));
            }
        }
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Reads {@code project.godot} [autoload] into {@link #autoloadPaths}; missing/unreadable → empty. */
    private void readAutoloads() {
        if (rootDir == null) return;
        Path godot = rootDir.resolve("project.godot");
        if (!Files.isRegularFile(godot)) return;
        try {
            boolean inAutoload = false;
            for (String line : Files.readAllLines(godot)) {
                String t = line.trim();
                if (t.startsWith("[")) { inAutoload = t.equals("[autoload]"); continue; }
                if (!inAutoload || t.isEmpty() || t.startsWith(";") || t.startsWith("#")) continue;
                int eq = t.indexOf('=');
                if (eq < 0) continue;
                String name = t.substring(0, eq).trim();
                String value = t.substring(eq + 1).trim();
                if (value.startsWith("\"")) value = value.substring(1);
                if (value.endsWith("\"")) value = value.substring(0, value.length() - 1);
                if (value.startsWith("*")) {
                    if (!name.isEmpty()) enabledAutoloads.add(name);   // only enabled autoloads are code types
                    value = value.substring(1);
                }
                if (!name.isEmpty() && !value.isEmpty()) autoloadPaths.put(name, value);
            }
        } catch (Exception e) {
            // unreadable → keep whatever was parsed; never fail the run
        }
    }

    private String relFile(File f) {
        Path abs = f.toPath().toAbsolutePath().normalize();
        Path rel = (rootDir == null) ? abs : safeRelativize(rootDir, abs);
        return rel.toString().replace(File.separatorChar, '/');
    }

    private static Path safeRelativize(Path root, Path abs) {
        try { return root.relativize(abs); } catch (IllegalArgumentException e) { return abs; }
    }

    private static String simpleName(String baseId) {
        int dot = baseId.lastIndexOf('.');
        return dot < 0 ? baseId : baseId.substring(dot + 1);
    }

    /** The number of top-level parameters in a signature (splits on top-level commas). */
    private static int countParams(String signatureText) {
        String p = GdscriptMemberIds.paramText(signatureText);
        if (p.isEmpty()) return 0;
        int count = 1, depth = 0;
        for (int i = 0; i < p.length(); i++) {
            char c = p.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) count++;
        }
        return count;
    }

    // ------------------------------------------------------------------
    // Edge resolution (Phase 04, precision-first)
    // ------------------------------------------------------------------

    /** Resolves a raw edge against the run-wide index; {@code null} drops the edge. */
    private String resolve(RawEdge re) {
        if (re.rawTarget() == null) return null;
        return switch (re.type()) {
            case EXTENDS -> resolveExtends(re.rawTarget(), re.relFile());
            case IMPORT -> resolveImportPath(re.rawTarget(), re.relFile());
            case FIELD, PARAM, RETURN -> resolveType(re.rawTarget());
            default -> null;
        };
    }

    /** EXTENDS target -> in-project baseId, or null. Handles: bare name, {@code "res://x.gd"}, {@code "rel/x.gd"}. */
    private String resolveExtends(String raw, String relFile) {
        String s = raw.trim();
        if (s.startsWith("\"") || s.startsWith("'")) {
            s = s.substring(1, s.endsWith("\"") || s.endsWith("'") ? s.length() - 1 : s.length()).trim();
            return resolveImportPath(s, relFile);          // a path form
        }
        return resolveBaseName(s);                          // a bare type name
    }

    /** A preload/load/extends path -> in-project baseId, or null. */
    private String resolveImportPath(String path, String relFile) {
        if (path == null) return null;
        String p = path.trim();
        if (p.startsWith("res://")) p = p.substring("res://".length());
        if (!p.endsWith(".gd")) return null;               // only .gd targets are code types
        // Absolute (res://) path: look up directly. Relative: resolve against the current file's dir.
        String candidate = p;
        if (!p.startsWith("/") && relFile != null && relFile.contains("/")) {
            candidate = relFile.substring(0, relFile.lastIndexOf('/') + 1) + p;
        }
        return pathToBaseId.get(candidate);
    }

    /** A declared type annotation -> in-project baseId, or null (Engine/unknown/ambiguous). */
    private String resolveType(String rawType) {
        if (rawType == null || rawType.isBlank()) return null;
        String s = rawType.trim();
        String r = resolveBaseName(stripToBaseName(s));
        if (r != null) return r;
        int lt = s.indexOf('[');                           // typed array Array[X] -> element type
        if (lt >= 0) {
            int gt = s.lastIndexOf(']');
            if (gt > lt) return resolveBaseName(stripToBaseName(s.substring(lt + 1, gt).trim()));
        }
        return null;
    }

    /** A base type name -> a declared in-project baseId, or null if unknown/ambiguous. */
    private String resolveBaseName(String name) {
        if (name == null || name.isEmpty()) return null;
        if (declaredBaseIds.contains(name)) return name;
        Set<String> hits = simpleNameToBaseIds.get(name);
        return (hits != null && hits.size() == 1) ? hits.iterator().next() : null;
    }

    // ------------------------------------------------------------------
    // Unresolved-reference warnings (Phase 07: log, dedupe, never fail)
    // ------------------------------------------------------------------

    /**
     * Logs a WARNING for an unresolved reference, at most once per (file, reference) per run.
     * Never throws, never fails the run.
     */
    private void warnUnresolved(String file, String ref) {
        if (warned.putIfAbsent(file + "\u0000" + ref, Boolean.TRUE) == null) {
            log.warning("Unresolved GDScript reference '" + ref + "' in " + file + " — no edge emitted");
        }
    }

    /**
     * A failed structural edge is only warned about when the reference is <em>plausibly in-project</em>:
     * a quoted path form ending in {@code .gd} (EXTENDS/IMPORT). Bare type names are not warned —
     * Engine types ({@code Node}, {@code Vector2}, …) are expected to stay unresolved.
     */
    private static boolean isPlausiblyInProjectEdge(RawEdge re) {
        if (re.type() != EdgeType.EXTENDS && re.type() != EdgeType.IMPORT) return false;
        String s = re.rawTarget() == null ? "" : re.rawTarget().trim();
        if (!(s.startsWith("\"") || s.startsWith("'"))) return false;
        String inner = s.length() >= 2
                ? s.substring(1, s.endsWith("\"") || s.endsWith("'") ? s.length() - 1 : s.length())
                : "";
        return inner.trim().endsWith(".gd");
    }

    /**
     * A failed call is only warned about when the receiver is <em>plausibly in-project</em>:
     * a typed receiver whose type resolves to a declared type but the method is missing, or a
     * {@code super} whose base resolves but the method is missing. Not warned: unqualified/
     * {@code self} calls (Engine methods like {@code print} are expected), constructors (they fall
     * back to the type node), and receivers on Engine types.
     */
    private boolean isPlausiblyInProjectCall(RawCall rc) {
        if (rc.constructor()) return false;
        if (rc.receiver() == null || rc.receiver().equals("self")) return false;
        if (rc.receiver().equals("super")) {
            return resolveExtends(firstBaseRaw.get(rc.container()), null) != null;
        }
        return resolveReceiverType(rc.receiver()) != null;
    }

    // ------------------------------------------------------------------
    // CALL edges (Phase 05, precision-first)
    // ------------------------------------------------------------------

    /**
     * Collects the raw calls of a func body into {@link #rawCalls}. The receiver of a recognized
     * call is reduced to a resolvable reference: {@code null}/{@code self}/{@code super} stay as-is
     * (stage 1), a typed receiver is replaced by its type text (stage 2), an enabled autoload name
     * stays as-is (stage 4), a constructor keeps its {@code X}/{@code preload("…")} receiver
     * (stage 3). Untyped receivers are dropped. Calls inside an inline {@code func(…)} lambda are
     * collected too — they belong to the enclosing func.
     */
    private void collectCalls(String sourceId, String container, GdscriptFileModel model, GdscriptFileModel.Func func, String relFile) {
        Map<String, String> receiverTypes = new LinkedHashMap<>();   // identifier -> declared type text
        for (GdscriptFileModel.Field f : model.fields) {
            if (f.typeText() != null) {
                receiverTypes.put(f.name(), f.typeText());
            }
        }
        for (ParamType p : paramNamesAndTypes(func.signatureText())) {
            if (p.type() != null) {
                receiverTypes.put(p.name(), p.type());
            }
        }
        for (String line : bodyLines(model.lines, func.fromLine(), func.toLine())) {
            harvestLocals(line, receiverTypes);
            harvestLambdaParams(line, receiverTypes);
            for (CallShape cs : findCallShapes(line)) {
                if (cs.name().equals("get_node") || cs.name().equals("Callable")) continue; // dynamic constructs
                if (cs.constructor()) {
                    rawCalls.add(new RawCall(sourceId, container, cs.receiver(), cs.name(), cs.arity(), true, relFile));
                } else if (cs.receiver() == null || cs.receiver().equals("self") || cs.receiver().equals("super")) {
                    rawCalls.add(new RawCall(sourceId, container, cs.receiver(), cs.name(), cs.arity(), false, relFile));
                } else {
                    String rtype = receiverTypes.get(cs.receiver());
                    if (rtype == null) {
                        if (!enabledAutoloads.contains(cs.receiver())) continue; // untyped receiver -> no edge
                        rtype = cs.receiver();
                    }
                    rawCalls.add(new RawCall(sourceId, container, rtype, cs.name(), cs.arity(), false, relFile));
                }
            }
        }
    }

    /**
     * The body lines of a func: the lines after the signature line (the line with the closing
     * {@code ):}), plus the tail of that line for one-liner funcs ({@code func f(): return x}).
     * A paren-less signature ({@code func g}) has its body on the following lines.
     */
    static List<String> bodyLines(String[] lines, int from, int to) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        boolean foundOpen = false;
        int sigEndLine = -1;
        int sigEndCol = -1;
        outer:
        for (int li = from; li < to && li < lines.length; li++) {
            // scan the masked line so parens inside strings/comments don't end the signature early;
            // masking is length-preserving, so sigEndCol indexes the original line below.
            String line = GdscriptStructureScanner.maskCommentsAndStrings(lines[li]);
            for (int ci = 0; ci < line.length(); ci++) {
                char c = line.charAt(ci);
                if (c == '(') {
                    depth++;
                    foundOpen = true;
                } else if (c == ')') {
                    depth--;
                    if (foundOpen && depth == 0) {
                        sigEndLine = li;
                        sigEndCol = ci;
                        break outer;
                    }
                }
            }
        }
        if (sigEndLine < 0) {
            for (int li = from + 1; li < to && li < lines.length; li++) out.add(lines[li]);
            return out;
        }
        String rest = lines[sigEndLine].substring(sigEndCol + 1);
        int colon = rest.indexOf(':');
        if (colon >= 0) rest = rest.substring(colon + 1);
        if (!rest.trim().isEmpty()) out.add(rest.trim());   // one-liner body
        for (int li = sigEndLine + 1; li < to && li < lines.length; li++) out.add(lines[li]);
        return out;
    }

    /**
     * The call shapes on a line: {@code name(args)} (receiver {@code null}), {@code recv.name(args)}
     * and {@code X.new(args)}/{@code preload("…").new(args)} (constructor). Shapes whose receiver
     * is a dynamic chain ({@code get_node(…)}, index {@code [}, null-safe {@code ?}, a longer
     * {@code a.b.c()} chain, or a non-preload/load call result) are skipped.
     */
    static List<CallShape> findCallShapes(String line) {
        // Mask comments/strings for DETECTION so a call inside a # comment or "…"/'…' string is
        // invisible. Name/receiver text and arity are read from the ORIGINAL line: masking is
        // length-preserving (indices align) and the original keeps string content (e.g. the
        // preload("…") receiver). The masked line has no quotes, so no in-string tracking is needed.
        String masked = GdscriptStructureScanner.maskCommentsAndStrings(line);
        List<CallShape> out = new ArrayList<>();
        for (int i = 0; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c != '(') continue;

            // The callee name: the identifier immediately before '('.
            int j = i - 1;
            while (j >= 0 && isIdentChar(masked.charAt(j))) j--;
            if (j + 1 >= i) continue;                       // no identifier (e.g. "if (")
            String name = line.substring(j + 1, i);

            String receiver = null;
            if (j >= 0 && masked.charAt(j) == '.') {
                int k = j - 1;
                if (k >= 0 && isIdentChar(masked.charAt(k))) {
                    int s = k;
                    while (s >= 0 && isIdentChar(masked.charAt(s))) s--;
                    if (s >= 0 && masked.charAt(s) == '.') continue;   // a longer chain: a.b.c()
                    receiver = line.substring(s + 1, k + 1);
                } else if (k >= 0 && masked.charAt(k) == ')') {
                    int m = matchingOpenParen(masked, k);
                    if (m < 0) continue;
                    int p = m - 1;
                    while (p >= 0 && isIdentChar(masked.charAt(p))) p--;
                    String fn = line.substring(p + 1, m);
                    if (fn.equals("preload") || fn.equals("load")) {
                        receiver = line.substring(p + 1, k + 1);
                    } else {
                        continue;                             // a dynamic chain: foo().bar()
                    }
                } else {
                    continue;                                 // '[', '?', or other non-identifier segment
                }
            }

            int close = matchingCloseParen(masked, i);
            if (close < 0) continue;                         // unbalanced on this line
            int arity = countArgs(line, i + 1, close);
            boolean constructor = receiver != null && name.equals("new");
            out.add(new CallShape(receiver, name, arity, constructor));
        }
        return out;
    }

    /** The index of the {@code (} matching the {@code )} at {@code idx}, or -1 (string-aware). */
    private static int matchingOpenParen(String line, int idx) {
        int depth = 0;
        boolean inStr = false;
        char quote = 0;
        for (int m = idx; m >= 0; m--) {
            char c = line.charAt(m);
            if (inStr) {
                if (c == quote) inStr = false;
                continue;
            }
            if (c == '"' || c == '\'') {
                inStr = true;
                quote = c;
                continue;
            }
            if (c == ')') depth++;
            else if (c == '(') {
                depth--;
                if (depth == 0) return m;
            }
        }
        return -1;
    }

    /** The index of the {@code )} matching the {@code (} at {@code idx}, or -1 when unbalanced (string-aware). */
    private static int matchingCloseParen(String line, int idx) {
        int depth = 0;
        boolean inStr = false;
        char quote = 0;
        for (int m = idx; m < line.length(); m++) {
            char c = line.charAt(m);
            if (inStr) {
                if (c == quote) inStr = false;
                continue;
            }
            if (c == '"' || c == '\'') {
                inStr = true;
                quote = c;
                continue;
            }
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) return m;
            }
        }
        return -1;
    }

    /** The number of top-level arguments between {@code (} and {@code )} (0 for empty, string-aware). */
    private static int countArgs(String line, int from, int to) {
        int depth = 0;
        int commas = 0;
        boolean any = false;
        boolean inStr = false;
        char quote = 0;
        for (int m = from; m < to; m++) {
            char c = line.charAt(m);
            if (inStr) {
                if (c == quote) inStr = false;
                continue;
            }
            if (c == '"' || c == '\'') {
                inStr = true;
                quote = c;
                any = true;                    // a string literal is an argument
                continue;
            }
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) commas++;
            if (!Character.isWhitespace(c)) any = true;
        }
        return any ? commas + 1 : 0;
    }

    /** A {@code var x: Type} local declaration -> {@code x → Type} (an untyped {@code var x = …} adds nothing). */
    private static void harvestLocals(String line, Map<String, String> receiverTypes) {
        String t = line.trim();
        if (!t.startsWith("var ") && !t.startsWith("var\t")) return;
        String rest = t.substring(3).trim();
        int end = 0;
        while (end < rest.length() && isIdentChar(rest.charAt(end))) end++;
        if (end == 0) return;
        String name = rest.substring(0, end);
        String after = rest.substring(end).trim();
        if (!after.startsWith(":")) return;    // var x = expr -> untyped
        String type = after.substring(1).trim();
        int cut = type.length();
        for (int i = 0; i < type.length(); i++) {
            char c = type.charAt(i);
            if (c == '=' || c == ':') {        // a default value or a property accessor
                cut = i;
                break;
            }
        }
        type = type.substring(0, cut).trim();
        if (!type.isEmpty()) receiverTypes.put(name, type);
    }

    /**
     * Typed parameters of an inline {@code func(…)} lambda on the line → name → type, so that calls
     * on them resolve. The lambda itself creates no node; its calls belong to the enclosing func.
     * Detection runs on the masked line (a {@code func} inside a string/comment is ignored); the
     * parameter text is read from the original line (masking is length-preserving, so indices align).
     */
    private static void harvestLambdaParams(String line, Map<String, String> receiverTypes) {
        String masked = GdscriptStructureScanner.maskCommentsAndStrings(line);
        for (int fi = masked.indexOf("func"); fi >= 0; fi = masked.indexOf("func", fi + 1)) {
            if (fi > 0 && isIdentChar(masked.charAt(fi - 1))) continue;   // part of a longer identifier
            int open = masked.indexOf('(', fi + 4);
            if (open < 0) continue;
            int close = matchingCloseParen(masked, open);
            if (close <= open) continue;
            String params = line.substring(open + 1, close);
            for (String part : splitTopLevel(params)) {
                String t = part.trim();
                int colon = t.indexOf(':');
                if (colon < 0) continue;                                  // untyped param
                String name = t.substring(0, colon).trim();
                String type = t.substring(colon + 1).trim();
                int depth = 0;
                for (int i = 0; i < type.length(); i++) {
                    char c = type.charAt(i);
                    if (c == '(' || c == '[' || c == '{') depth++;
                    else if (c == ')' || c == ']' || c == '}') depth--;
                    else if (c == '=' && depth == 0) { type = type.substring(0, i); break; }
                }
                type = type.trim();
                if (!name.isEmpty() && isIdentChar(name.charAt(0)) && !type.isEmpty()) {
                    receiverTypes.put(name, type);
                }
            }
        }
    }

    /** The names + declared types of a func's parameters ({@code name: Type} → typed, {@code name} → null). */
    private static List<ParamType> paramNamesAndTypes(String signatureText) {
        List<ParamType> out = new ArrayList<>();
        String p = GdscriptMemberIds.paramText(signatureText);
        if (p.isEmpty()) return out;
        for (String part : splitTopLevel(p)) {
            String t = part.trim();
            int depth = 0;
            for (int i = 0; i < t.length(); i++) {
                char c = t.charAt(i);
                if (c == '(' || c == '[' || c == '{') depth++;
                else if (c == ')' || c == ']' || c == '}') depth--;
                else if (c == '=' && depth == 0) {   // cut off the default value
                    t = t.substring(0, i);
                    break;
                }
            }
            t = t.trim();
            int colon = t.indexOf(':');
            String name;
            String type;
            if (colon >= 0) {
                name = t.substring(0, colon).trim();
                type = t.substring(colon + 1).trim();
                if (type.isEmpty()) type = null;
            } else {
                name = t;
                type = null;
            }
            if (!name.isEmpty() && isIdentChar(name.charAt(0))) {
                out.add(new ParamType(name, type));
            }
        }
        return out;
    }

    /** Resolves a raw call against the run-wide index; {@code null} drops the edge (precision-first). */
    private String resolveCall(RawCall rc) {
        String receiverBaseId;
        if (rc.constructor()) {
            receiverBaseId = resolveReceiverType(rc.receiver());
            if (receiverBaseId == null) return null;
            String init = lookupMethod(receiverBaseId, "_init", rc.arity());
            return (init != null) ? init : (declaredBaseIds.contains(receiverBaseId) ? receiverBaseId : null);
        }
        if (rc.receiver() == null || rc.receiver().equals("self")) {
            receiverBaseId = rc.container();                       // stage 1: the own class
        } else if (rc.receiver().equals("super")) {
            receiverBaseId = resolveExtends(firstBaseRaw.get(rc.container()), null);  // stage 1: the base
        } else {
            receiverBaseId = resolveReceiverType(rc.receiver());   // stage 2 (typed) / stage 4 (autoload)
        }
        if (receiverBaseId == null) return null;
        return lookupMethod(receiverBaseId, rc.name(), rc.arity());
    }

    /**
     * {@code name} + {@code arity} against a type and its in-project extends chain, most-derived
     * first: the first declaration in the chain wins (an override resolves to the subclass),
     * {@code null} when the name is not declared anywhere in the chain.
     */
    private String lookupMethod(String typeBaseId, String name, int arity) {
        Set<String> visited = new LinkedHashSet<>();
        String cur = typeBaseId;
        while (cur != null && visited.add(cur)) {
            Map<String, List<CallTarget>> byName = methodIndex.get(cur);
            if (byName != null) {
                List<CallTarget> all = byName.get(name);
                if (all != null) {
                    for (CallTarget t : all) {
                        if (t.arity() == arity) return t.id();
                    }
                }
            }
            String baseRaw = firstBaseRaw.get(cur);
            cur = (baseRaw == null) ? null : resolveExtends(baseRaw, null);
        }
        return null;
    }

    /**
     * A receiver reference (a type name, a {@code preload("…")}/{@code load("…")} expression, or an
     * autoload name) -> in-project baseId, or null (Engine/unknown/ambiguous/container type).
     */
    private String resolveReceiverType(String receiver) {
        if (receiver == null) return null;
        String s = receiver.trim();
        if (s.startsWith("preload(") || s.startsWith("load(")) {
            int open = s.indexOf('(');
            int close = s.lastIndexOf(')');
            if (close > open) {
                return resolveImportPath(unquote(s.substring(open + 1, close)), null);
            }
            return null;
        }
        if (s.indexOf('[') >= 0 || s.indexOf('<') >= 0) return null;  // a container type: engine methods only
        if (autoloadBaseIds.containsKey(s)) return autoloadBaseIds.get(s);   // stage 4
        return resolveBaseName(s);                                          // a type name
    }

    /** Strips one pair of surrounding quotes, if present. */
    private static String unquote(String s) {
        String t = s.trim();
        if (t.length() >= 2
                && ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'")))) {
            return t.substring(1, t.length() - 1);
        }
        return t;
    }

    private static boolean isIdentChar(char c) {
        return c != '\0' && (Character.isLetterOrDigit(c) || c == '_');
    }

    /** {@code "Array[Enemy]"} -> {@code "Array"}; {@code "Enemy"} -> {@code "Enemy"}; strips generic/array brackets + qualifiers. */
    private static String stripToBaseName(String s) {
        if (s == null) return null;
        String t = s.trim();
        int lt = t.indexOf('<'); if (lt >= 0) t = t.substring(0, lt);
        int lb = t.indexOf('['); if (lb >= 0) t = t.substring(0, lb);
        int dot = t.lastIndexOf('.');
        return (dot < 0) ? t : t.substring(dot + 1);
    }

    /** The declared types of a func's parameters (text of each {@code name: Type}, default values stripped). */
    private static List<String> paramTypes(String signatureText) {
        String p = GdscriptMemberIds.paramText(signatureText);
        List<String> out = new ArrayList<>();
        if (p.isEmpty()) return out;
        for (String part : splitTopLevel(p)) {
            int colon = part.indexOf(':');
            if (colon < 0) continue;                       // untyped param -> no edge
            String t = part.substring(colon + 1);
            int depth = 0;
            for (int i = 0; i < t.length(); i++) {
                char c = t.charAt(i);
                if (c == '(' || c == '[' || c == '{') depth++;
                else if (c == ')' || c == ']' || c == '}') depth--;
                else if (c == '=' && depth == 0) {        // cut off the default value
                    t = t.substring(0, i);
                    break;
                }
            }
            t = t.trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    /** The declared return type (text after {@code ->}), or null when the func has none. Package-visible for tests. */
    static String returnType(String signatureText) {
        if (signatureText == null) return null;
        // Mask each line so parens inside strings/comments don't end the signature early; masking
        // is length-preserving, so the indices below index the original text (the return type is
        // read from the original, keeping string content).
        String masked = String.join("\n", Arrays.stream(signatureText.split("\n", -1))
                .map(GdscriptStructureScanner::maskCommentsAndStrings).toList());
        int funcIdx = masked.indexOf("func");
        if (funcIdx < 0) return null;
        int openIdx = masked.indexOf('(', funcIdx);
        if (openIdx < 0) return null;
        int depth = 0;
        int closeIdx = -1;
        for (int i = openIdx; i < masked.length(); i++) {
            char c = masked.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') {
                depth--;
                if (depth == 0) {
                    closeIdx = i;
                    break;
                }
            }
        }
        if (closeIdx < 0) return null;
        String rest = signatureText.substring(closeIdx + 1).replaceAll("\\s+", " ").trim();
        if (!rest.startsWith("->")) return null;
        String t = rest.substring(2).trim();
        int colon = t.indexOf(':');                        // the block-opening ':' (a type never contains one)
        if (colon >= 0) t = t.substring(0, colon);
        t = t.trim();
        return t.isEmpty() ? null : t;
    }

    /** Splits on top-level commas (bracket/paren/brace aware). */
    private static List<String> splitTopLevel(String s) {
        List<String> out = new ArrayList<>();
        int depth = 0;
        int start = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '(' || c == '[' || c == '{') depth++;
            else if (c == ')' || c == ']' || c == '}') depth--;
            else if (c == ',' && depth == 0) {
                out.add(s.substring(start, i));
                start = i + 1;
            }
        }
        out.add(s.substring(start));
        return out;
    }

    private static String edgeKey(String source, String target, EdgeType type) {
        return source + '\u0000' + target + '\u0000' + type;
    }
}
