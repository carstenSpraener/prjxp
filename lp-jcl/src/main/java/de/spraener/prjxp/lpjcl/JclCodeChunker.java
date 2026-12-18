package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.util.ContentSplitter;
import de.spraener.prjxp.lpjcl.syntax.JclContainer;
import de.spraener.prjxp.lpjcl.syntax.JclFileModel;
import de.spraener.prjxp.lpjcl.syntax.JclStep;
import de.spraener.prjxp.lpjcl.syntax.JclStructureScanner;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Tiles a JCL file into {@link PxChunk}s without duplication:
 *
 * <ul>
 *   <li>one frame chunk per container (section {@code job} or {@code proc}) containing every
 *       raw line <em>outside</em> the steps (the {@code JOB}/{@code PROC} card,
 *       {@code SET}/{@code JCLLIB}/{@code INCLUDE} lines and comments);</li>
 *   <li>one chunk per step (section {@code step} or {@code procStep}) owning its exact line
 *       range (the {@code EXEC} line plus its {@code DD} lines and inline SYSIN payload).</li>
 * </ul>
 *
 * <p>The {@code EXEC} line belongs to the step chunk only — never to the frame. Content is
 * always the raw lines (including tabs) joined with {@code '\n'} plus one trailing
 * {@code '\n'}. There are no separate SYSIN chunks.
 *
 * <p>A file without a recognisable container yields a single {@code rawFile} chunk with the
 * whole content.
 */
public class JclCodeChunker implements PxChunker {

    public static final String JCL_CODE_MIME_TYPE = "text/x-jcl-code";
    public static final String MDKEY_CODESECTION = JclCodeSection.METADATA_KEY;

    private final int chunkSize;
    private final int overlap;

    public JclCodeChunker() {
        this(1500, 100);
    }

    public JclCodeChunker(int chunkSize, int overlap) {
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".jcl") || name.endsWith(".prc") || name.endsWith(".proc");
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        JclFileModel model = new JclStructureScanner().scan(f);
        // The reader already dropped the trailing empty element (the scanner's step/container
        // ranges are based on it); stripping again here would remove a real blank line and
        // desync the content from the stored line ranges.
        String[] rawLines = model.rawLines();
        if (model.containers().isEmpty()) {
            return rawFileChunks(f, rawLines).stream();
        }
        List<JclContainer> containers = new ArrayList<>(model.containers());
        containers.sort(Comparator.comparingInt(JclContainer::fromLine));
        List<PxChunk> chunks = new ArrayList<>();
        for (int i = 0; i < containers.size(); i++) {
            JclContainer container = containers.get(i);
            int nextFrom = i + 1 < containers.size() ? containers.get(i + 1).fromLine() : -1;
            chunks.addAll(chunkContainer(f, rawLines, container,
                    i == 0, i == containers.size() - 1, nextFrom));
        }
        return chunks.stream();
    }

    /**
     * Fallback for files without a container: one logical {@code rawFile} unit (split into
     * parts when larger than {@code chunkSize}) with the whole content and no {@code graph_node}.
     */
    private List<PxChunk> rawFileChunks(File f, String[] rawLines) {
        StringBuilder sb = new StringBuilder();
        for (String line : rawLines) {
            sb.append(line).append('\n');
        }
        List<PxChunk> parts = new ContentSplitter(chunkSize, overlap)
                .splitContent(sb, 0, rawLines.length,
                        () -> newChunk(f, f.getAbsolutePath(), null, JclCodeSection.RAW_FILE, null));
        if (!parts.isEmpty()) {
            return parts;
        }
        return List.of(PxChunk.create(c -> {
            c.setId(f.getAbsolutePath());
            c.setMimeType(JCL_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.getMetadata().put(MDKEY_CODESECTION, JclCodeSection.RAW_FILE.getName());
            c.setContent(sb.toString());
            c.setFromLine("1");
            c.setToLine("" + rawLines.length);
            c.setSize(sb.length());
            c.setTotal(1);
            c.setPart(0);
        }));
    }

    private List<PxChunk> chunkContainer(File f, String[] rawLines, JclContainer container,
                                          boolean first, boolean last, int nextContainerFrom) {
        String containerId = JclMemberIds.normalize(container.name());
        boolean isProc = container.proc();
        JclCodeSection frameSection = isProc ? JclCodeSection.PROC : JclCodeSection.JOB;
        JclCodeSection stepSection = isProc ? JclCodeSection.PROC_STEP : JclCodeSection.STEP;

        // mark the physical lines owned by the steps (the frame must not duplicate them)
        boolean[] covered = new boolean[rawLines.length];
        for (JclStep step : container.steps()) {
            for (int i = step.fromLine(); i <= step.toLine() && i < rawLines.length; i++) {
                covered[i] = true;
            }
        }

        int frameFrom = first ? 0 : container.fromLine();
        int frameTo = last ? rawLines.length - 1 : nextContainerFrom - 1;

        List<PxChunk> chunks = new ArrayList<>();

        // step chunks: the EXEC line plus its DD lines and inline SYSIN payload
        for (JclStep step : disambiguateSteps(container.steps())) {
            String stepId = JclMemberIds.stepId(containerId, step.name());
            StringBuilder sb = new StringBuilder();
            for (int i = step.fromLine(); i <= step.toLine() && i < rawLines.length; i++) {
                sb.append(rawLines[i]).append('\n');
            }
            String firstContentLine = rawLines[step.fromLine()].trim();
            chunks.addAll(new ContentSplitter(chunkSize, overlap)
                    .splitContent(sb, step.fromLine(), step.toLine() + 1, () -> {
                        PxChunk c = newChunk(f, JclMemberIds.fileScoped(f, stepId), containerId,
                                stepSection, containerId);
                        SymbolMetadata.applyMethod(c.getMetadata(),
                                JclCodeSection.STEP.getName(), containerId, step.name(),
                                firstContentLine);
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, stepId);
                        return c;
                    }));
        }

        // frame chunk: the container's lines outside the steps
        StringBuilder sb = new StringBuilder();
        for (int i = frameFrom; i <= frameTo && i < rawLines.length; i++) {
            if (!covered[i]) {
                sb.append(rawLines[i]).append('\n');
            }
        }
        if (sb.length() > 0) {
            chunks.addAll(new ContentSplitter(chunkSize, overlap)
                    .splitContent(sb, frameFrom, frameTo + 1, () -> {
                        PxChunk c = newChunk(f, JclMemberIds.fileScoped(f, containerId), null,
                                frameSection, containerId);
                        SymbolMetadata.applyClass(c.getMetadata(),
                                frameSection.getName(), containerId, containerId);
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, containerId);
                        return c;
                    }));
        }
        return chunks;
    }

    /**
     * Legacy JCL may repeat a step name (e.g. two {@code //STEP05} steps), which would yield
     * duplicate chunk ids. The first occurrence keeps its name; later ones get a {@code -N}
     * suffix so every id stays unique. {@link JclCodeGraphBuilder} applies the same
     * disambiguation so that every step chunk's {@code graph_node} resolves to a graph node.
     */
    static List<JclStep> disambiguateSteps(List<JclStep> steps) {
        Map<String, Integer> counts = new HashMap<>();
        List<JclStep> result = new ArrayList<>(steps.size());
        for (JclStep s : steps) {
            int n = counts.merge(s.name(), 1, Integer::sum);
            result.add(n == 1 ? s : new JclStep(s.name() + "-" + n, s.program(), s.proc(),
                    s.fromLine(), s.toLine(), s.dds()));
        }
        return result;
    }

    private static PxChunk newChunk(File f, String id, String parent,
                                    JclCodeSection section, String embeddingPrefix) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType(JCL_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.setEmbeddingPrefix(embeddingPrefix);
            c.getMetadata().put(MDKEY_CODESECTION, section.getName());
        });
    }
}
