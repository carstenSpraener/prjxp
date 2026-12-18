package de.spraener.prjxp.lpcobol.syntax;

import java.io.File;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans a COBOL source file into a {@link CobolFileModel} shared by the chunker
 * (phase 03) and the graph builder (phase 04).
 *
 * <p>All matching is case-insensitive and operates on the trimmed logical-line text.
 * All line numbers are 0-based indexes of the logical line's {@code fromLine}.
 *
 * <p>Known limits: a single-token statement in Area A that is not in the reserved set
 * (e.g. a user paragraph named {@code ABEND}) is a paragraph; dynamic dispatch via
 * tables is not resolved here.
 */
public final class CobolStructureScanner {

    private static final Set<String> RESERVED = Set.of(
            "IDENTIFICATION", "ENVIRONMENT", "DATA", "PROCEDURE", "SECTION", "DIVISION",
            "EXIT", "GOBACK", "CONTINUE", "STOP", "END-IF", "END-PERFORM", "END-EVALUATE",
            "END-READ", "END-WRITE", "END-REWRITE", "END-DELETE", "END-START",
            "END-SEARCH", "ELSE", "WHEN");

    private static final Pattern PROGRAM_ID = Pattern.compile(
            "PROGRAM-ID\\.?\\s*(\"?)([A-Z0-9@#$_-]+)\\1\\s*\\.?", Pattern.CASE_INSENSITIVE);
    /** {@code PROGRAM-ID.} with the program name on the following line (CardDemo does this). */
    private static final Pattern PROGRAM_ID_BARE = Pattern.compile(
            "^\\s*PROGRAM-ID\\.?\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern BARE_NAME = Pattern.compile(
            "^(\"?)([A-Z0-9@#$_-]+)\\1\\s*\\.?$", Pattern.CASE_INSENSITIVE);
    private static final Pattern END_PROGRAM = Pattern.compile(
            "END\\s+PROGRAM\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern DIVISION = Pattern.compile(
            "^(IDENTIFICATION|ENVIRONMENT|DATA|PROCEDURE)\\s+DIVISION", Pattern.CASE_INSENSITIVE);
    private static final Pattern PARAGRAPH = Pattern.compile(
            "^([A-Z0-9-]+)\\.$", Pattern.CASE_INSENSITIVE);
    private static final Pattern SECTION = Pattern.compile(
            "^([A-Z0-9-]+)\\s+SECTION\\.$", Pattern.CASE_INSENSITIVE);
    private static final Pattern RECORD = Pattern.compile(
            "^\\s*(01|1)\\s+([A-Z0-9][A-Z0-9-]*)\\.?\\s*", Pattern.CASE_INSENSITIVE);
    private static final Pattern LEVEL_77_66 = Pattern.compile(
            "^\\s*(77|66)\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern COPY = Pattern.compile(
            "\\bCOPY\\s+(\"?)([A-Z0-9@#$_-]+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern CALL_QUOTED = Pattern.compile(
            "\\bCALL\\s+([\"'])([A-Z0-9@#$_-]+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern CALL_IDENT = Pattern.compile(
            "\\bCALL\\s+([A-Z0-9][A-Z0-9-]*)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern XCTL = Pattern.compile(
            "\\bXCTL\\b.*?\\bPROGRAM\\s*\\(\\s*([\"']?)([A-Z0-9@#$_-]+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern LINK = Pattern.compile(
            "\\bLINK\\b.*?\\bPROGRAM\\s*\\(\\s*([\"']?)([A-Z0-9@#$_-]+)\\1", Pattern.CASE_INSENSITIVE);
    private static final Pattern PERFORM = Pattern.compile(
            "\\bPERFORM\\s+(?:[A-Z0-9-]+\\s+(?:THRU|THROUGH)\\s+)?([A-Z0-9][A-Z0-9-]*)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern GO_TO = Pattern.compile(
            "\\bGO TO\\s+([A-Z0-9-]+(?:\\s+[A-Z0-9-]+)*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern MOVE = Pattern.compile(
            "\\bMOVE\\s+(.+?)\\s+TO\\s+([A-Z0-9][A-Z0-9()-]*)", Pattern.CASE_INSENSITIVE);
    private static final Pattern QUOTED = Pattern.compile("^[\"'](.*)[\"']$", Pattern.DOTALL);

    private final CobolSourceReader reader = new CobolSourceReader();

    public CobolFileModel scan(File f) {
        CobolSource source;
        try {
            source = reader.read(f);
        } catch (java.io.IOException e) {
            throw new UncheckedIOException(e);
        }
        List<CobolLogicalLine> lines = source.codeLines();
        List<CobolProgram> programs = new ArrayList<>();
        int i = 0;
        while (i < lines.size()) {
            CobolLogicalLine line = lines.get(i);
            Matcher m = PROGRAM_ID.matcher(line.text());
            String name = null;
            int nameLine = -1;
            if (m.find()) {
                name = m.group(2).toUpperCase();
            } else if (PROGRAM_ID_BARE.matcher(line.text()).matches()) {
                // `PROGRAM-ID.` alone, name on one of the next lines: `COACTUPC.`
                for (int k = i + 1; k < lines.size() && k <= i + 3; k++) {
                    String candidate = lines.get(k).text().trim();
                    if (candidate.isEmpty()) {
                        continue;
                    }
                    Matcher bare = BARE_NAME.matcher(candidate);
                    if (bare.matches()) {
                        name = bare.group(2).toUpperCase();
                        nameLine = k;
                    }
                    break; // the first non-blank line decides — never search further
                }
            }
            if (name == null) {
                i++;
                continue;
            }
            int fromLine = line.fromLine();
            int toLine = lastLineToLine(lines);
            int endExecFrom = -1;
            int end = i + 1;
            while (end < lines.size() && !PROGRAM_ID.matcher(lines.get(end).text()).find()) {
                if (END_PROGRAM.matcher(lines.get(end).text().trim()).find()) {
                    toLine = lines.get(end).toLine(); // END PROGRAM ends it inclusively
                    endExecFrom = lines.get(end).fromLine();
                    end++;
                    break;
                }
                end++;
            }
            if (endExecFrom < 0 && end < lines.size()) {
                toLine = Math.min(toLine, lines.get(end).fromLine() - 1);
            }
            int endBoundaryFrom = endExecFrom >= 0 ? endExecFrom : toLine + 1;
            programs.add(scanProgram(name, fromLine, toLine, endBoundaryFrom, lines, i, end));
            i = end;
        }
        return new CobolFileModel(source, programs);
    }

    private static int lastLineToLine(List<CobolLogicalLine> lines) {
        return lines.isEmpty() ? -1 : lines.get(lines.size() - 1).toLine();
    }

    /**
     * @param endBoundaryFrom fromLine of the {@code END PROGRAM} line, or {@code toLine + 1}
     *                        when the program ends at EOF; members end before it.
     */
    private CobolProgram scanProgram(String name, int fromLine, int toLine, int endBoundaryFrom,
                                     List<CobolLogicalLine> lines, int start, int end) {
        List<CobolParagraph> paragraphs = new ArrayList<>();
        List<CobolRecord> records = new ArrayList<>();
        List<CobolCopyRef> copies = new ArrayList<>();
        List<CobolProgramRef> refs = new ArrayList<>();
        List<CobolMoveLiteral> moves = new ArrayList<>();
        List<CobolMoveTarget> moveTargets = new ArrayList<>();

        String division = null;
        CobolParagraph openParagraph = null;
        CobolRecord openRecord = null;
        // A level number only opens a new data item when it begins a new statement, i.e. the
        // previous code line ended with a period. A wrapped continuation such as
        // "1 THROUGH 12." (an 88-level VALUES clause) must not be read as a level-01 record.
        boolean prevEndedWithPeriod = true;

        for (int i = start; i < end; i++) {
            CobolLogicalLine line = lines.get(i);
            String text = line.text().trim();
            if (text.isEmpty()) {
                continue;
            }
            boolean areaA = inAreaA(line.text());
            boolean startsNewStatement = prevEndedWithPeriod;

            Matcher divisionM = DIVISION.matcher(text);
            boolean isDivision = divisionM.find();
            Matcher sectionM = areaA ? SECTION.matcher(text) : null;
            boolean isSection = sectionM != null && sectionM.find();
            Matcher paragraphM = areaA ? PARAGRAPH.matcher(text) : null;
            boolean isParagraph = paragraphM != null && paragraphM.find()
                    && !RESERVED.contains(paragraphM.group(1).toUpperCase());
            Matcher recordM = RECORD.matcher(line.text());
            boolean isRecord = "DATA".equals(division) && recordM.find() && startsNewStatement
                    && !"FILLER".equals(recordM.group(2).toUpperCase());
            boolean isLevel7766 = LEVEL_77_66.matcher(line.text()).find() && startsNewStatement;

            // close open members at boundaries
            if (openParagraph != null && "PROCEDURE".equals(division)
                    && (isDivision || isSection || isParagraph)) {
                openParagraph = close(openParagraph, line.fromLine(), endBoundaryFrom, toLine, paragraphs);
            }
            if (openRecord != null && (isRecord || isLevel7766 || isSection || isDivision)) {
                openRecord = close(openRecord, line.fromLine(), endBoundaryFrom, toLine, records);
            }

            if (isDivision) {
                division = divisionM.group(1).toUpperCase();
            }
            // paragraphs and sections are only recognised inside PROCEDURE DIVISION
            if ("PROCEDURE".equals(division) && isSection) {
                openParagraph = new CobolParagraph(sectionM.group(1).toUpperCase(),
                        line.fromLine(), -1);
            } else if ("PROCEDURE".equals(division) && isParagraph) {
                openParagraph = new CobolParagraph(paragraphM.group(1).toUpperCase(),
                        line.fromLine(), -1);
            }
            if (isRecord) {
                openRecord = new CobolRecord(recordM.group(2).toUpperCase(),
                        Integer.parseInt(recordM.group(1)), line.fromLine(), -1);
            }

            collectCopies(text, line, copies);
            collectRefs(text, line, refs);
            collectMoves(text, line, moves, moveTargets);
            prevEndedWithPeriod = text.endsWith(".");
        }
        if (openParagraph != null) {
            openParagraph = close(openParagraph, -1, endBoundaryFrom, toLine, paragraphs);
        }
        if (openRecord != null) {
            openRecord = close(openRecord, -1, endBoundaryFrom, toLine, records);
        }
        return new CobolProgram(name, fromLine, toLine, paragraphs, records,
                copies, refs, moves, moveTargets);
    }

    /**
     * Area A: fixed format first non-blank at index 7-10, free format no leading blanks
     * beyond 3. For fixed format the logical-line text is the code area (line index 7+);
     * for free format it is the whole line — in both cases Area A is the first four
     * columns of the text.
     */
    private static boolean inAreaA(String text) {
        int idx = firstNonBlank(text);
        return idx >= 0 && idx <= 3;
    }

    private static int firstNonBlank(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!Character.isWhitespace(text.charAt(i))) {
                return i;
            }
        }
        return -1;
    }

    /** @param boundaryFrom fromLine of the next boundary, or -1 for the program end. */
    private static CobolParagraph close(CobolParagraph open, int boundaryFrom,
                                        int endBoundaryFrom, int programToLine,
                                        List<CobolParagraph> paragraphs) {
        int toLine = boundaryFrom >= 0 ? boundaryFrom - 1
                : Math.min(programToLine, endBoundaryFrom - 1);
        paragraphs.add(new CobolParagraph(open.name(), open.fromLine(), toLine));
        return null;
    }

    /** @param boundaryFrom fromLine of the next boundary, or -1 for the program end. */
    private static CobolRecord close(CobolRecord open, int boundaryFrom,
                                     int endBoundaryFrom, int programToLine,
                                     List<CobolRecord> records) {
        int toLine = boundaryFrom >= 0 ? boundaryFrom - 1
                : Math.min(programToLine, endBoundaryFrom - 1);
        records.add(new CobolRecord(open.name(), open.level(), open.fromLine(), toLine));
        return null;
    }

    private static void collectCopies(String text, CobolLogicalLine line, List<CobolCopyRef> copies) {
        Matcher m = COPY.matcher(text);
        while (m.find()) {
            copies.add(new CobolCopyRef(m.group(2).toUpperCase(), line.fromLine()));
        }
    }

    private static void collectRefs(String text, CobolLogicalLine line, List<CobolProgramRef> refs) {
        Matcher call = CALL_QUOTED.matcher(text);
        if (call.find()) {
            refs.add(new CobolProgramRef(call.group(2).toUpperCase(), CobolRefKind.CALL,
                    line.fromLine(), true));
        } else {
            Matcher ident = CALL_IDENT.matcher(text);
            if (ident.find()) {
                refs.add(new CobolProgramRef(ident.group(1).toUpperCase(), CobolRefKind.CALL,
                        line.fromLine(), false));
            }
        }
        Matcher xctl = XCTL.matcher(text);
        if (xctl.find()) {
            refs.add(new CobolProgramRef(xctl.group(2).toUpperCase(), CobolRefKind.XCTL,
                    line.fromLine(), !xctl.group(1).isEmpty()));
        }
        Matcher link = LINK.matcher(text);
        if (link.find()) {
            refs.add(new CobolProgramRef(link.group(2).toUpperCase(), CobolRefKind.LINK,
                    line.fromLine(), !link.group(1).isEmpty()));
        }
        Matcher perform = PERFORM.matcher(text);
        if (perform.find()) {
            refs.add(new CobolProgramRef(perform.group(1).toUpperCase(), CobolRefKind.PERFORM,
                    line.fromLine(), false));
        }
        Matcher gotoM = GO_TO.matcher(text);
        if (gotoM.find()) {
            for (String token : gotoM.group(1).split("\\s+")) {
                if ("DEPENDING".equalsIgnoreCase(token)) {
                    break; // drop DEPENDING and everything after it
                }
                refs.add(new CobolProgramRef(token.toUpperCase(), CobolRefKind.GOTO,
                        line.fromLine(), false));
            }
        }
    }

    private static void collectMoves(String text, CobolLogicalLine line,
                                     List<CobolMoveLiteral> moves, List<CobolMoveTarget> moveTargets) {
        Matcher m = MOVE.matcher(text);
        while (m.find()) {
            String target = m.group(2);
            if (target.contains("(") || target.contains(")")) {
                continue; // subscripted target: skip
            }
            moveTargets.add(new CobolMoveTarget(target.toUpperCase(), line.fromLine()));
            Matcher quoted = QUOTED.matcher(m.group(1).trim());
            if (quoted.find()) {
                moves.add(new CobolMoveLiteral(target.toUpperCase(), quoted.group(1), line.fromLine()));
            }
        }
    }
}
