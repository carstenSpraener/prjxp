package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.util.ContentSplitter;
import de.spraener.prjxp.lppl1.syntax.PliFileModel;
import de.spraener.prjxp.lppl1.syntax.PliLabel;
import de.spraener.prjxp.lppl1.syntax.PliProcedure;
import de.spraener.prjxp.lppl1.syntax.PliStructureScanner;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Tiles a PL/I source file into {@link PxChunk}s without duplication:
 *
 * <ul>
 *   <li>one {@code header} chunk (id {@code FILEBASE.PROLOGUE}) for the lines above the first
 *       top-level procedure (compiler directives and prologue comments);</li>
 *   <li>one {@code procedure} frame per top-level procedure containing every raw line outside
 *       its directly nested procedures and labels;</li>
 *   <li>one {@code procedure} chunk per nested procedure and one {@code label} chunk per
 *       labelled statement group, each owning its exact line range.</li>
 * </ul>
 *
 * <p>Content is always the raw lines (including comment lines, blank lines and inline comments)
 * joined with {@code '\n'} plus one trailing {@code '\n'} (lossless). Only {@code fromLine}/
 * {@code toLine} derive from the analysis model. {@code graph_node} is stamped on top-level and
 * nested procedures only; {@code header} and {@code label} chunks carry none.
 *
 * <p>A {@code .pli}/{@code .pl1} file without any procedure yields a single {@code rawFile}
 * chunk with the whole content.
 */
public class PliCodeChunker implements PxChunker {

    public static final String PLI_CODE_MIME_TYPE = "text/x-pl1-code";
    public static final String MDKEY_CODESECTION = PliCodeSection.METADATA_KEY;

    private final int chunkSize;
    private final int overlap;

    public PliCodeChunker() {
        this(1200, 100);
    }

    public PliCodeChunker(int chunkSize, int overlap) {
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".pli") || name.endsWith(".pl1");
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        PliFileModel model = new PliStructureScanner().scan(f);
        String[] rawLines = model.rawLines();
        if (model.procedures().isEmpty()) {
            return rawFileChunks(f, rawLines).stream();
        }
        List<PxChunk> chunks = new ArrayList<>();
        int firstFrom = model.procedures().get(0).fromLine();
        if (firstFrom > 0) {
            chunks.addAll(headerChunk(f, rawLines, 0, firstFrom - 1));
        }
        for (PliProcedure proc : model.procedures()) {
            chunks.addAll(chunkProcedure(f, rawLines, proc, null, proc.name()));
        }
        return chunks.stream();
    }

    /**
     * Fallback for files without any procedure: one {@code rawFile} unit (split into parts when
     * larger than {@code chunkSize}) with the whole content and no {@code graph_node}.
     */
    private List<PxChunk> rawFileChunks(File f, String[] rawLines) {
        StringBuilder sb = new StringBuilder();
        for (String line : rawLines) {
            sb.append(line).append('\n');
        }
        List<PxChunk> parts = new ContentSplitter(chunkSize, overlap)
                .splitContent(sb, 0, rawLines.length,
                        () -> newChunk(f, f.getAbsolutePath(), null, PliCodeSection.RAW_FILE, null));
        if (!parts.isEmpty()) {
            return parts;
        }
        return List.of(PxChunk.create(c -> {
            c.setId(f.getAbsolutePath());
            c.setMimeType(PLI_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.getMetadata().put(MDKEY_CODESECTION, PliCodeSection.RAW_FILE.getName());
            c.setContent(sb.toString());
            c.setFromLine("1");
            c.setToLine("" + rawLines.length);
            c.setSize(sb.length());
            c.setTotal(1);
            c.setPart(0);
        }));
    }

    /** The header (prologue) chunk: lines {@code [fromLine, toLine]}, no {@code graph_node}. */
    private List<PxChunk> headerChunk(File f, String[] rawLines, int fromLine, int toLine) {
        StringBuilder sb = new StringBuilder();
        for (int i = fromLine; i <= toLine && i < rawLines.length; i++) {
            sb.append(rawLines[i]).append('\n');
        }
        if (sb.length() == 0) {
            return List.of();
        }
        String id = PliMemberIds.prologueId(f);
        String embeddingPrefix = PliMemberIds.fileBase(f);
        return new ContentSplitter(chunkSize, overlap)
                .splitContent(sb, fromLine, toLine + 1,
                        () -> newChunk(f, PliMemberIds.fileScoped(f, id), null,
                                PliCodeSection.HEADER, embeddingPrefix));
    }

    /**
     * Emits one procedure frame (its own lines minus directly nested procedures and labels) and
     * recurses depth-first into its nested procedures and labels.
     */
    private List<PxChunk> chunkProcedure(File f, String[] rawLines, PliProcedure proc,
                                         String parent, String topLevelName) {
        List<PxChunk> chunks = new ArrayList<>();
        String id = proc.qualifiedName();

        boolean[] covered = new boolean[rawLines.length];
        for (PliProcedure child : proc.procedures()) {
            for (int i = child.fromLine(); i <= child.toLine() && i < rawLines.length; i++) {
                covered[i] = true;
            }
        }
        for (PliLabel label : proc.labels()) {
            for (int i = label.fromLine(); i <= label.toLine() && i < rawLines.length; i++) {
                covered[i] = true;
            }
        }
        StringBuilder sb = new StringBuilder();
        for (int i = proc.fromLine(); i <= proc.toLine() && i < rawLines.length; i++) {
            if (!covered[i]) {
                sb.append(rawLines[i]).append('\n');
            }
        }
        String signatureLine = rawLines[proc.fromLine()].trim();
        if (sb.length() > 0) {
            chunks.addAll(new ContentSplitter(chunkSize, overlap)
                    .splitContent(sb, proc.fromLine(), proc.toLine() + 1, () -> {
                        PxChunk c = newChunk(f, PliMemberIds.fileScoped(f, id), parent,
                                PliCodeSection.PROCEDURE, topLevelName);
                        if (proc.parent() == null) {
                            SymbolMetadata.applyClass(c.getMetadata(),
                                    PliCodeSection.PROCEDURE.getName(), proc.qualifiedName(), proc.name());
                        } else {
                            SymbolMetadata.applyMethod(c.getMetadata(),
                                    PliCodeSection.PROCEDURE.getName(), proc.parent(), proc.name(),
                                    signatureLine);
                        }
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, proc.qualifiedName());
                        return c;
                    }));
        }
        for (PliProcedure child : proc.procedures()) {
            chunks.addAll(chunkProcedure(f, rawLines, child, id, topLevelName));
        }
        for (PliLabel label : proc.labels()) {
            chunks.addAll(labelChunk(f, rawLines, proc, label, topLevelName));
        }
        return chunks;
    }

    /** A label chunk owning its exact line range; no {@code graph_node} and no symbol metadata. */
    private List<PxChunk> labelChunk(File f, String[] rawLines, PliProcedure proc, PliLabel label,
                                     String topLevelName) {
        String id = PliMemberIds.labelId(proc.qualifiedName(), label.name());
        StringBuilder sb = new StringBuilder();
        for (int i = label.fromLine(); i <= label.toLine() && i < rawLines.length; i++) {
            sb.append(rawLines[i]).append('\n');
        }
        if (sb.length() == 0) {
            return List.of();
        }
        return new ContentSplitter(chunkSize, overlap)
                .splitContent(sb, label.fromLine(), label.toLine() + 1,
                        () -> newChunk(f, PliMemberIds.fileScoped(f, id), proc.qualifiedName(),
                                PliCodeSection.LABEL, topLevelName));
    }

    @SuppressWarnings("unchecked") // PxChunk.create(Consumer<PxChunk>...) varargs; a single consumer is always passed
    private static PxChunk newChunk(File f, String id, String parent,
                                    PliCodeSection section, String embeddingPrefix) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType(PLI_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.setEmbeddingPrefix(embeddingPrefix);
            c.getMetadata().put(MDKEY_CODESECTION, section.getName());
        });
    }
}
