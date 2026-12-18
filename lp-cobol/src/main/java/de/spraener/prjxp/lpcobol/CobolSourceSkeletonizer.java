package de.spraener.prjxp.lpcobol;

import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.lpcobol.syntax.CobolFileModel;
import de.spraener.prjxp.lpcobol.syntax.CobolLogicalLine;
import de.spraener.prjxp.lpcobol.syntax.CobolParagraph;
import de.spraener.prjxp.lpcobol.syntax.CobolProgram;
import de.spraener.prjxp.lpcobol.syntax.CobolRecord;
import de.spraener.prjxp.lpcobol.syntax.CobolStructureScanner;

import java.io.File;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reduces a COBOL source file to its declarations for docpipe: the program (or copybook) name,
 * one line per {@code 01} record (the record's first raw line, stripped) and one line per
 * paragraph/section. Bodies, field internals ({@code 05}/{@code 10}/{@code 15}) and comments
 * are omitted. Deterministic: the output depends only on the scanned structure.
 *
 * <p>Supports {@code .cbl}/{@code .cob}/{@code .cpy} (case-insensitive); {@code .bms} is not
 * supported. On a scan failure {@link #skeletonize} returns {@code ""} (never throws).
 */
public class CobolSourceSkeletonizer implements SourceSkeletonizer {

    private static final Set<String> SUPPORTED_ENDINGS = Set.of("cbl", "cob", "cpy");

    /** A {@code 01}-level record header (the same pattern the structure scanner uses). */
    private static final Pattern RECORD = Pattern.compile(
            "^\\s*(01|1)\\s+([A-Z0-9][A-Z0-9-]*)\\.?\\s*", Pattern.CASE_INSENSITIVE);

    @Override
    public boolean supports(File sourceFile, String ending) {
        String normalized = normalizeEnding(ending);
        if (!SUPPORTED_ENDINGS.contains(normalized)) {
            return false;
        }
        return sourceFile.getName().toLowerCase(Locale.ROOT).endsWith("." + normalized);
    }

    @Override
    public String skeletonize(File sourceFile) throws Exception {
        try {
            CobolFileModel model = new CobolStructureScanner().scan(sourceFile);
            return buildSkeleton(sourceFile, model);
        } catch (Exception e) {
            return "";
        }
    }

    private String buildSkeleton(File sourceFile, CobolFileModel model) {
        String[] rawLines = model.source().rawLines();
        StringBuilder sb = new StringBuilder();
        List<CobolProgram> programs = model.programs();

        if (!programs.isEmpty()) {
            for (CobolProgram program : programs) {
                sb.append("* program ").append(program.name()).append('\n');
                sb.append("PROGRAM-ID. ").append(program.name()).append(".\n");
                if (!program.records().isEmpty()) {
                    sb.append("* records\n");
                    for (CobolRecord record : program.records()) {
                        sb.append(rawLineAt(rawLines, record.fromLine())).append('\n');
                    }
                }
                if (!program.paragraphs().isEmpty()) {
                    sb.append("* paragraphs\n");
                    for (CobolParagraph paragraph : program.paragraphs()) {
                        sb.append(paragraph.name()).append(".\n");
                    }
                }
            }
            return sb.toString();
        }

        // No PROGRAM-ID: a copybook (or an unstructured file). Emit the copybook name and its
        // 01 records; paragraphs are absent.
        if (isCopybook(sourceFile)) {
            sb.append("* copybook ").append(CobolMemberIds.fileBase(sourceFile)).append('\n');
            for (CobolLogicalLine line : model.source().codeLines()) {
                Matcher m = RECORD.matcher(line.text());
                if (m.find() && !"FILLER".equals(m.group(2).toUpperCase(Locale.ROOT))) {
                    sb.append(rawLineAt(rawLines, line.fromLine())).append('\n');
                }
            }
        }
        return sb.toString();
    }

    private static boolean isCopybook(File sourceFile) {
        return sourceFile.getName().toLowerCase(Locale.ROOT).endsWith(".cpy");
    }

    /** The record's first raw line, stripped (keeps level, name and any trailing period). */
    private static String rawLineAt(String[] rawLines, int fromLine) {
        if (fromLine < 0 || fromLine >= rawLines.length) {
            return "";
        }
        return rawLines[fromLine].strip();
    }

    private static String normalizeEnding(String ending) {
        String normalized = ending == null ? "" : ending.toLowerCase(Locale.ROOT);
        return normalized.startsWith(".") ? normalized.substring(1) : normalized;
    }
}
