package de.spraener.prjxp.lpvisualbasic;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.util.ContentSplitter;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicFileModel;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicMember;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicStructureScanner;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicType;
import de.spraener.prjxp.lpvisualbasic.syntax.VisualBasicTypeKind;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

public class VisualBasicCodeChunker implements PxChunker {
    public static final String VISUAL_BASIC_CODE_MIME_TYPE = "text/x-visual-basic-code";
    public static final String MDKEY_CODESECTION = "visualbasic_code_section";

    private static final java.util.Set<String> SUPPORTED_ENDINGS = java.util.Set.of("vb", "bas", "cls", "frm");

    private static final java.util.logging.Logger log = java.util.logging.Logger.getLogger(VisualBasicCodeChunker.class.getName());

    private final int chunkSize = Integer.getInteger("visualbasic.chunksize", 1300);
    private final int overlap  = Integer.getInteger("visualbasic.chunkoverlap", 100);

    private final VisualBasicStructureScanner scanner = new VisualBasicStructureScanner();

    @Override
    public Stream<PxChunk> chunk(File f) {
        try {
            VisualBasicFileModel model = scanner.scan(f);

            List<PxChunk> chunks = new ArrayList<>();
            chunks.addAll(createHeaderChunk(f, model));
            chunks.addAll(createMethodChunks(f, model));
            chunks.addAll(createFrameChunk(f, model));
            if (chunks.isEmpty()) {
                chunks.addAll(createFallbackFrameChunk(f, model));
            }
            return chunks.stream();
        } catch (Exception e) {
            log.warning("Exception while chunking file " + f.getAbsolutePath() + ": " + e.getMessage());
            return Stream.of();
        }
    }

    @Override
    public boolean matches(java.io.File f) {
        String name = f.getName().toLowerCase(java.util.Locale.ROOT);
        int dot = name.lastIndexOf('.');
        return dot >= 0 && SUPPORTED_ENDINGS.contains(name.substring(dot + 1));
    }

    private Collection<PxChunk> createHeaderChunk(File f, VisualBasicFileModel model) {
        int toLine = model.headerToLine();
        if (toLine == 0) {
            return List.of();
        }
        String idSuffix = containsImports(model.lines().subList(0, toLine)) ? ".imports" : ".header";
        return split(readLines(model.lines(), 0, toLine), 0, toLine, () ->
                createChunk(f, model.moduleName(), model.moduleName() + idSuffix, VisualBasicCodeSection.IMPORTS));
    }

    private boolean containsImports(List<String> lines) {
        return lines.stream().anyMatch(line -> line.trim().toLowerCase().startsWith("imports "));
    }

    private Collection<PxChunk> createMethodChunks(File f, VisualBasicFileModel model) {
        List<PxChunk> chunks = new ArrayList<>();
        VisualBasicType type = model.primaryType();
        String embeddingPrefix = type.kind() == VisualBasicTypeKind.IMPLICIT
                ? model.moduleName()
                : model.moduleName() + " " + type.name();
        for (VisualBasicMember member : model.members()) {
            String id = model.memberId(member);
            if (member.docStartLine() >= 0) {
                chunks.addAll(split(readLines(model.lines(), member.docStartLine(), member.startLine()), member.docStartLine(), member.startLine(), () ->
                        createChunk(f, id, id + ".doc", VisualBasicCodeSection.METHOD_DOC,
                                c -> c.setEmbeddingPrefix(embeddingPrefix))));
            }
            chunks.addAll(
                    split(readLines(model.lines(), member.startLine(), member.endLine()), member.startLine(), member.endLine(), () ->
                    createChunk(f, model.parentId(), id, VisualBasicCodeSection.METHOD,
                            c -> c.setEmbeddingPrefix(embeddingPrefix),
                            c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, model.memberId(member))))
            );
        }
        return chunks;
    }

    private Collection<PxChunk> createFrameChunk(File f, VisualBasicFileModel model) {
        VisualBasicType type = model.primaryType();
        boolean hasContainer = type.kind() != VisualBasicTypeKind.IMPLICIT;
        int fromLine = hasContainer ? type.startLine() : 0;
        int toLine = hasContainer ? type.endLine() : model.lines().size();

        StringBuilder content = new StringBuilder();
        int line = 0;
        while (line < model.lines().size()) {
            if (isInsideMember(model.members(), line)) {
                VisualBasicMember member = memberAt(model.members(), line);
                content.append(model.lines().get(member.startLine())).append('\n');
                line = member.endLine();
                continue;
            }
            if (!hasContainer || line < toLine) {
                content.append(model.lines().get(line)).append('\n');
            }
            line++;
        }
        return split(content, fromLine, toLine, () ->
                createChunk(f, null, model.parentId(), VisualBasicCodeSection.CLASS_FRAME,
                        c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, model.parentId())));
    }

    private Collection<PxChunk> createFallbackFrameChunk(File f, VisualBasicFileModel model) {
        return split(readLines(model.lines(), 0, model.lines().size()), 0, model.lines().size(), () ->
                createChunk(f, null, model.parentId(), VisualBasicCodeSection.CLASS_FRAME,
                        c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, model.parentId())));
    }

    private boolean isInsideMember(List<VisualBasicMember> members, int line) {
        return memberAt(members, line) != null;
    }

    private VisualBasicMember memberAt(List<VisualBasicMember> members, int line) {
        for (VisualBasicMember member : members) {
            if (line >= member.startLine() && line < member.endLine()) {
                return member;
            }
        }
        return null;
    }

    private List<PxChunk> split(String content, int fromLine, int toLine, java.util.function.Supplier<PxChunk> chunkSupplier) {
        return new ContentSplitter(this.chunkSize, this.overlap).splitContent(content, fromLine, toLine, chunkSupplier);
    }

    private List<PxChunk> split(StringBuilder content, int fromLine, int toLine, java.util.function.Supplier<PxChunk> chunkSupplier) {
        return new ContentSplitter(this.chunkSize, this.overlap).splitContent(content, fromLine, toLine, chunkSupplier);
    }

    private PxChunk createChunk(File f, String parent, String id, VisualBasicCodeSection section, Consumer<PxChunk>... refiner) {
        PxChunk result = PxChunk.create(
                c -> c.setMimeType(VISUAL_BASIC_CODE_MIME_TYPE),
                c -> c.setParent(parent),
                c -> c.setId(id),
                c -> c.setFile(f.getAbsolutePath()),
                c -> c.getMetadata().put(MDKEY_CODESECTION, section.getName())
        );
        if( refiner != null ) {
            for( Consumer<PxChunk> r : refiner ) {
                r.accept(result);
            }
        }
        return result;
    }

    private String readLines(List<String> codeLines, int from, int to) {
        StringBuilder content = new StringBuilder();
        for (int i = from; i < to && i < codeLines.size(); i++) {
            content.append(codeLines.get(i)).append('\n');
        }
        return content.toString();
    }

    private String capitalize(String value) {
        String lower = value.toLowerCase();
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }
}
