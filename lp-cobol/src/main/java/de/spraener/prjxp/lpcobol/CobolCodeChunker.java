package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.model.SymbolMetadata;
import de.spraener.prjxp.common.util.ContentSplitter;
import de.spraener.prjxp.lpcobol.syntax.CobolFileModel;
import de.spraener.prjxp.lpcobol.syntax.CobolFormat;
import de.spraener.prjxp.lpcobol.syntax.CobolLogicalLine;
import de.spraener.prjxp.lpcobol.syntax.CobolParagraph;
import de.spraener.prjxp.lpcobol.syntax.CobolProgram;
import de.spraener.prjxp.lpcobol.syntax.CobolRecord;
import de.spraener.prjxp.lpcobol.syntax.CobolSourceReader;
import de.spraener.prjxp.lpcobol.syntax.CobolStructureScanner;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Tiles a COBOL program or copybook into {@link PxChunk}s without duplication:
 *
 * <ul>
 *   <li>one frame chunk per program (section {@code program}) or per copybook file
 *       (section {@code copybook}) containing every raw line outside the members;</li>
 *   <li>one chunk per paragraph/section (section {@code paragraph}) and per {@code 01}
 *       record (section {@code record} / {@code copybookRecord}) owning its exact line
 *       range, extended upward over immediately preceding comment lines.</li>
 * </ul>
 *
 * <p>Content is always the raw lines (including columns 73-80 and tabs) joined with
 * {@code '\n'} plus one trailing {@code '\n'}. {@code COPY} statements stay in the frame
 * (no separate copy chunk: duplicate {@code COPY NAME} statements would create duplicate
 * ids); the graph carries the {@code IMPORT} relation.
 *
 * <p>A {@code .cbl}/{@code .cob} file without {@code PROGRAM-ID} yields a single
 * {@code rawFile} chunk with the whole content.
 */
public class CobolCodeChunker implements PxChunker {

    public static final String COBOL_CODE_MIME_TYPE = "text/x-cobol-code";
    public static final String MDKEY_CODESECTION = CobolCodeSection.METADATA_KEY;

    /**
     * {@code 01}-level record header for copybooks. The structure scanner only collects
     * records inside programs, so copybook records are detected here with the same
     * pattern and boundary rules (next {@code 01}/{@code 1}, {@code 77} or {@code 66}).
     */
    private static final Pattern COPYBOOK_RECORD = Pattern.compile(
            "^\\s*(01|1)\\s+([A-Z0-9][A-Z0-9-]*)\\.?\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEVEL_77_66 = Pattern.compile(
            "^\\s*(77|66)\\s+", Pattern.CASE_INSENSITIVE);

    private final int chunkSize;
    private final int overlap;

    public CobolCodeChunker() {
        this(1200, 100);
    }

    public CobolCodeChunker(int chunkSize, int overlap) {
        this.chunkSize = chunkSize;
        this.overlap = overlap;
    }

    @Override
    public boolean matches(File f) {
        String name = f.getName().toLowerCase(Locale.ROOT);
        return name.endsWith(".cbl") || name.endsWith(".cob") || name.endsWith(".cpy");
    }

    @Override
    public Stream<PxChunk> chunk(File f) {
        CobolFileModel model = new CobolStructureScanner().scan(f);
        String[] rawLines = stripTrailingEmpty(model.source().rawLines());
        CobolFormat format = model.source().format();
        if (isCopybook(f)) {
            return chunkCopybook(f, rawLines, format, model.source().codeLines()).stream();
        }
        if (model.programs().isEmpty()) {
            return rawFileChunks(f, rawLines).stream();
        }
        List<CobolProgram> programs = new ArrayList<>(model.programs());
        programs.sort(Comparator.comparingInt(CobolProgram::fromLine));
        List<PxChunk> chunks = new ArrayList<>();
        for (int i = 0; i < programs.size(); i++) {
            CobolProgram program = programs.get(i);
            int nextFrom = i + 1 < programs.size() ? programs.get(i + 1).fromLine() : -1;
            chunks.addAll(chunkProgram(f, rawLines, format, program,
                    i == 0, i == programs.size() - 1, nextFrom));
        }
        return chunks.stream();
    }

    private static boolean isCopybook(File f) {
        return f.getName().toLowerCase(Locale.ROOT).endsWith(".cpy");
    }

    /**
     * The reader splits with {@code -1}, so a file ending in a line break yields a
     * trailing empty element. It is dropped so that line ranges (and the stored
     * 1-based {@code toLine}) refer to real file lines only.
     */
    static String[] stripTrailingEmpty(String[] rawLines) {
        if (rawLines.length > 0 && rawLines[rawLines.length - 1].isEmpty()) {
            return Arrays.copyOf(rawLines, rawLines.length - 1);
        }
        return rawLines;
    }

    /**
     * Fallback for files without {@code PROGRAM-ID}: one logical {@code rawFile} unit
     * (split into parts when larger than {@code chunkSize}) with the whole content and
     * no {@code graph_node}.
     */
    private List<PxChunk> rawFileChunks(File f, String[] rawLines) {
        StringBuilder sb = new StringBuilder();
        for (String line : rawLines) {
            sb.append(line).append('\n');
        }
        List<PxChunk> parts = new ContentSplitter(chunkSize, overlap)
                .splitContent(sb, 0, rawLines.length,
                        () -> newChunk(f, f.getAbsolutePath(), null, CobolCodeSection.RAW_FILE, null));
        if (!parts.isEmpty()) {
            return parts;
        }
        return List.of(PxChunk.create(c -> {
            c.setId(f.getAbsolutePath());
            c.setMimeType(COBOL_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.getMetadata().put(MDKEY_CODESECTION, CobolCodeSection.RAW_FILE.getName());
            c.setContent(sb.toString());
            c.setFromLine("1");
            c.setToLine("" + rawLines.length);
            c.setSize(sb.length());
            c.setTotal(1);
            c.setPart(0);
        }));
    }

    private List<PxChunk> chunkProgram(File f, String[] rawLines, CobolFormat format,
                                       CobolProgram program, boolean first, boolean last,
                                       int nextProgramFrom) {
        boolean[] covered = new boolean[rawLines.length];
        int floor = first ? 0 : program.fromLine();

        List<Member> members = new ArrayList<>();
        for (CobolParagraph p : program.paragraphs()) {
            members.add(new Member(p.name(), p.fromLine(), p.toLine(), CobolCodeSection.PARAGRAPH));
        }
        for (CobolRecord r : program.records()) {
            members.add(new Member(r.name(), r.fromLine(), r.toLine(), CobolCodeSection.RECORD));
        }
        members.sort(Comparator.comparingInt(Member::fromLine));
        members = disambiguate(members);

        List<PxChunk> chunks = new ArrayList<>();
        int prevEnd = -1;
        for (Member member : members) {
            int from = extendOverComments(member.fromLine(), rawLines, format,
                    Math.max(floor, prevEnd + 1));
            for (int i = from; i <= member.toLine() && i < rawLines.length; i++) {
                covered[i] = true;
            }
            chunks.addAll(emitMember(f, rawLines, program.name(), member, from));
            prevEnd = member.toLine();
        }

        int frameFrom = first ? 0 : program.fromLine();
        int frameTo = last ? rawLines.length - 1 : nextProgramFrom - 1;
        StringBuilder sb = new StringBuilder();
        for (int i = frameFrom; i <= frameTo && i < rawLines.length; i++) {
            if (!covered[i]) {
                sb.append(rawLines[i]).append('\n');
            }
        }
        if (sb.length() > 0) {
            String name = program.name();
            chunks.addAll(new ContentSplitter(chunkSize, overlap)
                    .splitContent(sb, frameFrom, frameTo + 1, () -> {
                        PxChunk c = newChunk(f, CobolMemberIds.fileScoped(f, name), null,
                                CobolCodeSection.PROGRAM, name);
                        SymbolMetadata.applyClass(c.getMetadata(),
                                CobolCodeSection.PROGRAM.getName(), name, name);
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, name);
                        return c;
                    }));
        }
        return chunks;
    }

    private List<PxChunk> chunkCopybook(File f, String[] rawLines, CobolFormat format,
                                        List<CobolLogicalLine> codeLines) {
        String owner = CobolMemberIds.copybookId(f);
        boolean[] covered = new boolean[rawLines.length];

        List<Member> members = scanCopybookRecords(codeLines);
        members.sort(Comparator.comparingInt(Member::fromLine));

        List<PxChunk> chunks = new ArrayList<>();
        int prevEnd = -1;
        for (Member member : members) {
            int from = extendOverComments(member.fromLine(), rawLines, format,
                    Math.max(0, prevEnd + 1));
            for (int i = from; i <= member.toLine() && i < rawLines.length; i++) {
                covered[i] = true;
            }
            chunks.addAll(emitMember(f, rawLines, owner, member, from));
            prevEnd = member.toLine();
        }

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < rawLines.length; i++) {
            if (!covered[i]) {
                sb.append(rawLines[i]).append('\n');
            }
        }
        if (sb.length() > 0) {
            chunks.addAll(new ContentSplitter(chunkSize, overlap)
                    .splitContent(sb, 0, rawLines.length, () -> {
                        PxChunk c = newChunk(f, CobolMemberIds.fileScoped(f, owner), null,
                                CobolCodeSection.COPYBOOK, owner);
                        SymbolMetadata.applyClass(c.getMetadata(),
                                CobolCodeSection.COPYBOOK.getName(), owner, owner);
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, owner);
                        return c;
                    }));
        }
        return chunks;
    }

    /**
     * Copybook records: {@code 01}-level groups (not {@code FILLER}) closed by the next
     * {@code 01}/{@code 1}, {@code 77} or {@code 66} level or EOF.
     */
    private static List<Member> scanCopybookRecords(List<CobolLogicalLine> codeLines) {
        List<Member> members = new ArrayList<>();
        String openName = null;
        int openFrom = -1;
        int lastLine = codeLines.isEmpty() ? -1 : codeLines.get(codeLines.size() - 1).toLine();
        // A level number only opens a record when it begins a new statement (the previous code
        // line ended with a period); a wrapped "1 THROUGH 12." continuation is not a record.
        boolean prevEndedWithPeriod = true;
        for (CobolLogicalLine line : codeLines) {
            String text = line.text().trim();
            if (text.isEmpty()) {
                continue;
            }
            boolean startsNewStatement = prevEndedWithPeriod;
            Matcher record = COPYBOOK_RECORD.matcher(line.text());
            boolean isRecord = record.find() && startsNewStatement
                    && !"FILLER".equals(record.group(2).toUpperCase(Locale.ROOT));
            boolean isBoundary = isRecord
                    || (LEVEL_77_66.matcher(line.text()).find() && startsNewStatement);
            if (openName != null && isBoundary) {
                members.add(new Member(openName, openFrom, line.fromLine() - 1,
                        CobolCodeSection.COPYBOOK_RECORD));
                openName = null;
            }
            if (isRecord) {
                openName = record.group(2).toUpperCase(Locale.ROOT);
                openFrom = line.fromLine();
            }
            prevEndedWithPeriod = text.endsWith(".");
        }
        if (openName != null) {
            members.add(new Member(openName, openFrom, lastLine, CobolCodeSection.COPYBOOK_RECORD));
        }
        return disambiguate(members);
    }

    /**
     * Legacy sources may repeat a member name (e.g. two paragraphs both named {@code DBR999}),
     * which would yield duplicate chunk ids. The first occurrence keeps its name; later ones get
     * a {@code -N} suffix so every id stays unique.
     */
    private static List<Member> disambiguate(List<Member> members) {
        Map<String, Integer> counts = new HashMap<>();
        List<Member> result = new ArrayList<>(members.size());
        for (Member m : members) {
            int n = counts.merge(m.name(), 1, Integer::sum);
            result.add(n == 1 ? m : new Member(m.name() + "-" + n, m.fromLine(), m.toLine(), m.section()));
        }
        return result;
    }

    /**
     * Extends {@code fromLine} upward over immediately preceding comment lines; a blank
     * line or a non-comment line stops the extension, as does {@code limit}.
     */
    private static int extendOverComments(int fromLine, String[] rawLines, CobolFormat format,
                                          int limit) {
        int from = fromLine;
        while (from > limit && from - 1 >= 0
                && CobolSourceReader.isCommentLine(rawLines[from - 1], format)
                && !rawLines[from - 1].trim().isEmpty()) {
            from--;
        }
        return from;
    }

    private List<PxChunk> emitMember(File f, String[] rawLines, String owner, Member member,
                                     int from) {
        String id = CobolMemberIds.recordId(owner, member.name());
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= member.toLine() && i < rawLines.length; i++) {
            sb.append(rawLines[i]).append('\n');
        }
        String firstContentLine = rawLines[from].trim();
        return new ContentSplitter(chunkSize, overlap)
                .splitContent(sb, from, member.toLine() + 1, () -> {
                    PxChunk c = newChunk(f, CobolMemberIds.fileScoped(f, id), owner,
                            member.section(), owner);
                    if (member.section() == CobolCodeSection.PARAGRAPH) {
                        SymbolMetadata.applyMethod(c.getMetadata(),
                                CobolCodeSection.PARAGRAPH.getName(), owner, member.name(),
                                firstContentLine);
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, id);
                    }
                    // records and copybook records are not graph nodes: no graph_node
                    return c;
                });
    }

    private static PxChunk newChunk(File f, String id, String parent,
                                    CobolCodeSection section, String embeddingPrefix) {
        return PxChunk.create(c -> {
            c.setId(id);
            c.setParent(parent);
            c.setMimeType(COBOL_CODE_MIME_TYPE);
            c.setFile(f.getAbsolutePath());
            c.setEmbeddingPrefix(embeddingPrefix);
            c.getMetadata().put(MDKEY_CODESECTION, section.getName());
        });
    }

    /** A paragraph or record member with its (possibly comment-extended) range. */
    private record Member(String name, int fromLine, int toLine, CobolCodeSection section) {
    }
}
