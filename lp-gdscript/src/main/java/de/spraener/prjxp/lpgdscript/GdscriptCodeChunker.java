package de.spraener.prjxp.lpgdscript;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.util.ContentSplitter;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * Line/indentation-based chunker for GDScript (.gd) files. The structural scan lives in
 * {@link GdscriptStructureScanner} (shared with the code-graph builder); this chunker consumes
 * the resulting {@link GdscriptFileModel} and emits the header/fields/func/funcDoc/misc
 * sections as {@link PxChunk}s.
 */
public class GdscriptCodeChunker implements PxChunker {

    public static final String GDSCRIPT_CODE_MIME_TYPE = "text/x-gdscript-code";

    private final ContentSplitter splitter;
    private final GdscriptStructureScanner scanner = new GdscriptStructureScanner();

    public GdscriptCodeChunker() {
        this(1000, 100);
    }

    public GdscriptCodeChunker(int chunkSize, int overlap) {
        this.splitter = new ContentSplitter(chunkSize, overlap);
    }

    @Override
    public boolean matches(File f) {
        return f.getName().endsWith(".gd");
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        GdscriptFileModel model = scanner.scan(f);
        if (model.lines.length == 0) {
            return rawFallback(f, null);
        }
        String baseId = GdscriptMemberIds.baseId(model.className, f.getName());
        String className = (model.className != null && !model.className.isBlank())
                ? model.className
                : baseId.endsWith(".gd") ? baseId.substring(0, baseId.length() - ".gd".length()) : baseId;

        if (model.sections.isEmpty()) {
            return rawFallback(f, model.lines);
        }
        List<Section> sections = toSections(model, baseId, className);
        List<PxChunk> chunks = new ArrayList<>();
        for (Section s : sections) {
            chunks.addAll(emitSection(s, model.lines, f));
        }
        return chunks.stream();
    }

    // ------------------------------------------------------------------
    // Section derivation (driven by the model)
    // ------------------------------------------------------------------

    /**
     * Derives the emission sections (ids/parents) from the model's section tiling. The tiling
     * itself (types/spans, inner classes already expanded) comes from the scanner; only the
     * id/parent derivation happens here, with the same rules as before this extraction.
     */
    private List<Section> toSections(GdscriptFileModel model, String baseId, String className) {
        List<Section> result = new ArrayList<>();
        String[] lines = model.lines;
        List<GdscriptFileModel.Section> modelSections = model.sections;
        for (int i = 0; i < modelSections.size(); i++) {
            GdscriptFileModel.Section gs = modelSections.get(i);
            Scope scope = resolveScope(model, baseId, className, null, gs);
            GdscriptCodeSection type = GdscriptCodeSection.fromName(gs.type());
            String id;
            String parent;
            switch (type) {
                case HEADER -> {
                    id = scope.baseId();
                    parent = scope.parent();
                }
                case FIELDS -> {
                    id = scope.baseId() + ".fields";
                    parent = scope.baseId();
                }
                case FUNC -> {
                    id = funcId(scope.baseId(), lines, gs.fromLine(), gs.toLine());
                    parent = scope.baseId();
                }
                case FUNC_DOC -> {
                    GdscriptFileModel.Section next = i + 1 < modelSections.size() ? modelSections.get(i + 1) : null;
                    String funcId = next != null ? funcId(scope.baseId(), lines, next.fromLine(), next.toLine()) : "";
                    id = funcId + ".doc";
                    parent = funcId;
                }
                default -> { // MISC
                    id = scope.baseId() + ".misc." + gs.fromLine();
                    parent = scope.baseId();
                }
            }
            result.add(new Section(type, gs.fromLine(), gs.toLine(), id, parent, scope.baseId(), scope.className()));
        }
        return result;
    }

    /**
     * Resolves the id scope (baseId/className/parent) of a section by matching its span against
     * the model's inner-class spans (recursively). The tiling is disjoint, so a section is
     * either top-level or contained in exactly one inner class.
     */
    private Scope resolveScope(GdscriptFileModel model, String baseId, String className, String parent,
                               GdscriptFileModel.Section gs) {
        for (GdscriptFileModel.InnerClass ic : model.innerClasses) {
            if (ic.fromLine() <= gs.fromLine() && gs.toLine() <= ic.toLine()) {
                int shift = ic.fromLine() + 1;
                GdscriptFileModel.Section gsBody =
                        new GdscriptFileModel.Section(gs.type(), gs.fromLine() - shift, gs.toLine() - shift);
                return resolveScope(ic.body(), baseId + "." + ic.name(), ic.name(), baseId, gsBody);
            }
        }
        return new Scope(baseId, className, parent);
    }

    private static String funcId(String baseId, String[] lines, int from, int to) {
        return baseId + "." + GdscriptStructureScanner.parseFuncName(lines[from])
                + "(" + GdscriptStructureScanner.parseFuncParams(lines, from, to) + ")";
    }

    // ------------------------------------------------------------------
    // Chunk emission
    // ------------------------------------------------------------------

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private List<PxChunk> emitSection(Section s, String[] lines, File f) {
        String content = joinLines(lines, s.from0, s.to0);
        GdscriptCodeSection type = s.type;
        String baseId = s.baseId;
        String className = s.className;

        Supplier<PxChunk> supplier = () -> PxChunk.create(c -> {
            c.setId(s.id);
            c.setParent(s.parent);
            c.setMimeType(GDSCRIPT_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.setEmbeddingPrefix(className);
            c.getMetadata().put(GdscriptCodeSection.METADATA_KEY, type.getName());
            switch (type) {
                case HEADER -> SymbolMetadata.applyClass(c.getMetadata(), "header", baseId, className);
                case FIELDS -> SymbolMetadata.applyClass(c.getMetadata(), "fields", baseId, className);
                case FUNC -> SymbolMetadata.applyMethod(c.getMetadata(), "func", baseId,
                        GdscriptStructureScanner.parseFuncName(lines[s.from0]),
                        parseFuncDeclaration(lines, s.from0, s.to0));
                case FUNC_DOC -> SymbolMetadata.applyMethod(c.getMetadata(), "funcDoc", baseId,
                        funcNameFromId(s.parent), lines[s.from0].trim());
                default -> { /* MISC / RAW_FILE: no symbol metadata */ }
            }
            // graph_node: byte-identical to the graph node id (the host rebases it for no-class_name files).
            switch (type) {
                case HEADER -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, s.id);   // s.id == baseId == type node id
                case FUNC   -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, s.id);   // s.id == baseId.name(params) == method node id
                default -> { /* fields / funcDoc / misc / rawFile: no graph_node */ }
            }
        });
        return splitter.splitContent(content, s.from0, s.to0, supplier);
    }

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private Stream<PxChunk> rawFallback(File f, String[] lines) {
        String abs = f.getAbsolutePath();
        if (lines == null) {
            return Stream.of(PxChunk.create(c -> {
                c.setId(abs);
                c.setMimeType(GDSCRIPT_CODE_MIME_TYPE);
                c.setFile(abs);
                c.setContent("");
                c.getMetadata().put(GdscriptCodeSection.METADATA_KEY, GdscriptCodeSection.RAW_FILE.getName());
            }));
        }
        String content = joinLines(lines, 0, lines.length);
        Supplier<PxChunk> supplier = () -> PxChunk.create(c -> {
            c.setId(abs);
            c.setMimeType(GDSCRIPT_CODE_MIME_TYPE);
            c.setFile(abs);
            c.getMetadata().put(GdscriptCodeSection.METADATA_KEY, GdscriptCodeSection.RAW_FILE.getName());
        });
        return splitter.splitContent(content, 0, lines.length, supplier).stream();
    }

    // ------------------------------------------------------------------
    // Emission helpers
    // ------------------------------------------------------------------

    private static String funcNameFromId(String funcId) {
        int dot = funcId.lastIndexOf('.');
        String rest = dot >= 0 ? funcId.substring(dot + 1) : funcId;
        int open = rest.indexOf('(');
        return open > 0 ? rest.substring(0, open) : rest;
    }

    private static String parseFuncDeclaration(String[] lines, int from, int to) {
        return GdscriptStructureScanner.signatureText(lines, from, to).replaceAll("\\s+", " ").trim();
    }

    private static String joinLines(String[] lines, int from, int to) {
        StringBuilder sb = new StringBuilder();
        int end = Math.min(to, lines.length);
        for (int i = from; i < end; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------
    // Internal models
    // ------------------------------------------------------------------

    private record Scope(String baseId, String className, String parent) {}

    private static final class Section {
        GdscriptCodeSection type;
        int from0;
        int to0;
        String id;
        String parent;
        String baseId;
        String className;

        Section(GdscriptCodeSection type, int from0, int to0, String id, String parent,
                String baseId, String className) {
            this.type = type;
            this.from0 = from0;
            this.to0 = to0;
            this.id = id;
            this.parent = parent;
            this.baseId = baseId;
            this.className = className;
        }
    }
}
