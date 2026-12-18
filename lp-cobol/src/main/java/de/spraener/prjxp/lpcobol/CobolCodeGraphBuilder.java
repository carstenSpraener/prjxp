package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.lpcobol.syntax.CobolCopyRef;
import de.spraener.prjxp.lpcobol.syntax.CobolFileModel;
import de.spraener.prjxp.lpcobol.syntax.CobolMoveLiteral;
import de.spraener.prjxp.lpcobol.syntax.CobolMoveTarget;
import de.spraener.prjxp.lpcobol.syntax.CobolParagraph;
import de.spraener.prjxp.lpcobol.syntax.CobolRecord;
import de.spraener.prjxp.lpcobol.syntax.CobolProgram;
import de.spraener.prjxp.lpcobol.syntax.CobolProgramRef;
import de.spraener.prjxp.lpcobol.syntax.CobolRefKind;
import de.spraener.prjxp.lpcobol.syntax.CobolStructureScanner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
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
 * Builds the raw COBOL knowledge graph: programs, paragraphs, copybooks and BMS
 * mapsets/maps with {@code CONTAINS}, {@code CALL} and {@code IMPORT} edges.
 *
 * <p>Resolution is static and precision-first: a direct literal always resolves; an
 * identifier resolves only when every {@code MOVE} to that data name in the same program
 * writes the same literal and no non-literal {@code MOVE} targets it. Dynamic names
 * (ambiguous or non-literal) produce no edge — never a guess. The host weights and merges
 * the raw graph; this builder returns unrated nodes.
 *
 * <p>The class is not thread-safe: the host calls {@link #beginRun(Path)} once,
 * {@link #process(File)} per matching file, then {@link #build()}.
 */
public class CobolCodeGraphBuilder implements CodeGraphBuilder {

    public static final String LANGUAGE = "cobol";

    private static final Logger LOG = Logger.getLogger(CobolCodeGraphBuilder.class.getName());

    private static final Pattern BMS_MAPSET = Pattern.compile(
            "^\\s*([A-Z0-9@#$]+)\\s+DFHMSD\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern BMS_MAP = Pattern.compile(
            "^\\s*([A-Z0-9@#$]+)\\s+DFHMDI\\b", Pattern.CASE_INSENSITIVE);

    private final CobolStructureScanner scanner = new CobolStructureScanner();

    private Path rootDir;
    private final Map<String, GraphNode> nodes = new LinkedHashMap<>();
    private final Set<String> copybookNames = new LinkedHashSet<>();
    private final Set<String> programNames = new LinkedHashSet<>();
    private final List<RawProgramRef> rawRefs = new ArrayList<>();
    private final List<RawCopyRef> rawCopies = new ArrayList<>();
    private final Map<String, ProgramState> programStates = new LinkedHashMap<>();
    private final List<GraphEdge> edges = new ArrayList<>();
    private final Set<String> edgeKeys = new LinkedHashSet<>();

    private record RawProgramRef(String sourceProgram, String sourceParagraph, String target,
                                 EdgeType type, Mode mode, boolean literal) {}

    private record RawCopyRef(String sourceProgram, String target) {}

    private enum Mode { PROGRAM, PARAGRAPH }

    /** Per-program data for single-literal propagation and paragraph lookup. */
    private static final class ProgramState {
        final Set<String> paragraphNames = new LinkedHashSet<>();
        final Map<String, List<String>> literalsByTarget = new LinkedHashMap<>();
        final Map<String, Integer> targetCounts = new LinkedHashMap<>();
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".cbl") || name.endsWith(".cob")
                || name.endsWith(".cpy") || name.endsWith(".bms");
    }

    @Override
    public void beginRun(Path projectRoot) {
        this.rootDir = projectRoot;
        nodes.clear();
        copybookNames.clear();
        programNames.clear();
        rawRefs.clear();
        rawCopies.clear();
        programStates.clear();
        edges.clear();
        edgeKeys.clear();
    }

    @Override
    public void process(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        try {
            if (name.endsWith(".bms")) {
                processBms(f);
            } else if (name.endsWith(".cpy")) {
                processCopybook(f);
            } else {
                CobolFileModel model = scanner.scan(f);
                for (CobolProgram program : model.programs()) {
                    processProgram(f, program);
                }
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Skipping " + f + ": " + e.getMessage(), e);
        }
    }

    @Override
    public CodeGraph build() {
        for (RawProgramRef raw : rawRefs) {
            resolveProgramRef(raw);
        }
        for (RawCopyRef raw : rawCopies) {
            String target = CobolMemberIds.normalize(raw.target());
            if (target.isEmpty()) {
                continue;
            }
            boolean external = !copybookNames.contains(target);
            addEdge(raw.sourceProgram(), target, EdgeType.IMPORT, external);
        }
        return new CodeGraph(List.copyOf(nodes.values()), List.copyOf(edges));
    }

    // ------------------------------------------------------------------ process

    private void processProgram(File f, CobolProgram program) {
        String rel = relFile(f);
        String programId = CobolMemberIds.normalize(program.name());
        addNode(GraphNode.type(programId, rel, LANGUAGE));
        programNames.add(programId);

        ProgramState state = programStates.computeIfAbsent(programId, k -> new ProgramState());

        // Same disambiguation as the chunker, so a paragraph chunk's graph_node (e.g.
        // PROG.DBR999-2) resolves to a node; without it the second same-named paragraph
        // would be dropped here.
        for (CobolParagraph para : disambiguateParagraphs(program)) {
            String paraName = CobolMemberIds.normalize(para.name());
            String paraId = CobolMemberIds.paragraphId(programId, paraName);
            addNode(GraphNode.method(paraId, rel, LANGUAGE));
            addEdge(programId, paraId, EdgeType.CONTAINS, false);
            state.paragraphNames.add(paraName);
        }

        for (CobolProgramRef ref : program.refs()) {
            String sourcePara = owningParagraph(program, ref.line());
            rawRefs.add(new RawProgramRef(programId, sourcePara, ref.target(),
                    EdgeType.CALL, modeOf(ref.kind()), ref.literal()));
        }

        for (CobolCopyRef copy : program.copies()) {
            rawCopies.add(new RawCopyRef(programId, copy.name()));
        }

        for (CobolMoveLiteral lit : program.moves()) {
            state.literalsByTarget
                    .computeIfAbsent(lit.target(), k -> new ArrayList<>())
                    .add(lit.literal());
        }
        for (CobolMoveTarget t : program.moveTargets()) {
            state.targetCounts.merge(t.target(), 1, Integer::sum);
        }
    }

    /**
     * The program's paragraphs with disambiguated names, numbered exactly like
     * {@link CobolCodeChunker}: paragraphs and records merged and sorted by {@code fromLine}
     * (stable), the first occurrence of a name keeps it, later ones get a {@code -N} suffix.
     * Records are part of the name sequence (they disambiguate in the chunker too) but are
     * not graph nodes, so only paragraphs are returned.
     */
    private static List<CobolParagraph> disambiguateParagraphs(CobolProgram program) {
        record Entry(String name, int fromLine, CobolParagraph paragraph) {}
        List<Entry> entries = new ArrayList<>();
        for (CobolParagraph p : program.paragraphs()) {
            entries.add(new Entry(p.name(), p.fromLine(), p));
        }
        for (CobolRecord r : program.records()) {
            entries.add(new Entry(r.name(), r.fromLine(), null));
        }
        entries.sort(Comparator.comparingInt(Entry::fromLine));
        Map<String, Integer> counts = new HashMap<>();
        List<CobolParagraph> result = new ArrayList<>();
        for (Entry e : entries) {
            int n = counts.merge(e.name(), 1, Integer::sum);
            if (e.paragraph() != null) {
                String name = n == 1 ? e.name() : e.name() + "-" + n;
                result.add(new CobolParagraph(name, e.paragraph().fromLine(), e.paragraph().toLine()));
            }
        }
        return result;
    }

    private void processCopybook(File f) {
        String id = CobolMemberIds.fileBase(f);
        addNode(GraphNode.type(id, relFile(f), LANGUAGE));
        copybookNames.add(id);
    }

    private void processBms(File f) throws IOException {
        String content = Files.readString(f.toPath(), StandardCharsets.UTF_8);
        String[] rawLines = CobolCodeChunker.stripTrailingEmpty(
                content.split("\r\n|\r|\n", -1));
        String mapset = bmsMapsetName(rawLines, f);
        String rel = relFile(f);
        addNode(GraphNode.type(mapset, rel, LANGUAGE));
        for (String map : bmsMapNames(rawLines)) {
            String mapId = CobolMemberIds.bmsMapId(mapset, map);
            addNode(GraphNode.type(mapId, rel, LANGUAGE));
            addEdge(mapset, mapId, EdgeType.CONTAINS, false);
        }
    }

    // ------------------------------------------------------------------ helpers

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

    private static Mode modeOf(CobolRefKind kind) {
        return switch (kind) {
            case PERFORM, GOTO -> Mode.PARAGRAPH;
            case CALL, XCTL, LINK -> Mode.PROGRAM;
        };
    }

    /** The paragraph whose range contains {@code line}, or {@code null} for the program node. */
    private static String owningParagraph(CobolProgram program, int line) {
        for (CobolParagraph para : program.paragraphs()) {
            if (para.fromLine() <= line && line <= para.toLine()) {
                return CobolMemberIds.normalize(para.name());
            }
        }
        return null;
    }

    private static String bmsMapsetName(String[] rawLines, File f) {
        for (String line : rawLines) {
            Matcher m = BMS_MAPSET.matcher(line);
            if (m.find()) {
                return m.group(1).toUpperCase(Locale.ROOT);
            }
        }
        return CobolMemberIds.fileBase(f);
    }

    private static List<String> bmsMapNames(String[] rawLines) {
        List<String> names = new ArrayList<>();
        for (String line : rawLines) {
            Matcher m = BMS_MAP.matcher(line);
            if (m.find()) {
                names.add(m.group(1).toUpperCase(Locale.ROOT));
            }
        }
        return names;
    }

    // ------------------------------------------------------------------ build

    private void resolveProgramRef(RawProgramRef raw) {
        String target = CobolMemberIds.normalize(raw.target());
        if (target.isEmpty()) {
            return;
        }
        if (raw.mode() == Mode.PROGRAM) {
            String prop = resolveIdentifier(raw.sourceProgram(), raw);
            if (prop == null) {
                return; // dynamic identifier: emit no edge (a literal never resolves to null)
            }
            target = CobolMemberIds.normalize(prop);
        }
        String source = raw.sourceParagraph() != null
                ? CobolMemberIds.paragraphId(raw.sourceProgram(), raw.sourceParagraph())
                : raw.sourceProgram();
        if (raw.mode() == Mode.PARAGRAPH) {
            if (!declaresParagraph(raw.sourceProgram(), target)) {
                return; // PERFORM/GO TO of an undeclared paragraph: emit nothing
            }
            String targetId = CobolMemberIds.paragraphId(raw.sourceProgram(), target);
            addEdge(source, targetId, EdgeType.CALL, false);
        } else {
            boolean external = !programNames.contains(target);
            addEdge(source, target, EdgeType.CALL, external);
        }
    }

    private boolean declaresParagraph(String program, String name) {
        ProgramState state = programStates.get(program);
        return state != null && state.paragraphNames.contains(name);
    }

    /**
     * Single-literal propagation. A literal target resolves unchanged. An identifier
     * resolves to its unique literal only when it has at least one literal {@code MOVE},
     * all literals are equal (case-sensitive) and every {@code MOVE} to it was a literal
     * {@code MOVE}; otherwise {@code null} (dynamic).
     */
    private String resolveIdentifier(String program, RawProgramRef raw) {
        if (raw.literal()) {
            return raw.target();
        }
        ProgramState state = programStates.get(program);
        if (state == null) {
            return null;
        }
        String target = raw.target();
        List<String> literals = state.literalsByTarget.get(target);
        if (literals == null || literals.isEmpty()) {
            return null;
        }
        int count = state.targetCounts.getOrDefault(target, 0);
        if (count != literals.size()) {
            return null; // a non-literal MOVE to this target disqualifies it
        }
        String first = literals.get(0);
        for (String lit : literals) {
            if (!lit.equals(first)) {
                return null; // ambiguous: not all literals equal
            }
        }
        return first;
    }
}
