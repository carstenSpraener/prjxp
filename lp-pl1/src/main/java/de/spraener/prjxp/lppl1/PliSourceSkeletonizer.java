package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.lppl1.syntax.PliFileModel;
import de.spraener.prjxp.lppl1.syntax.PliProcedure;
import de.spraener.prjxp.lppl1.syntax.PliSource;
import de.spraener.prjxp.lppl1.syntax.PliSourceReader;
import de.spraener.prjxp.lppl1.syntax.PliStatement;
import de.spraener.prjxp.lppl1.syntax.PliStructureScanner;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Reduces a PL/I source file to its declarations for docpipe: one {@code * procedure
 * <qualified>} line per procedure (top-level and nested, in file order) followed by the
 * procedure's signature statement, then one line per level-1 declaration
 * ({@code DCL 1 …}). Executable statements ({@code CALL}, {@code IF}, {@code DO}, {@code READ},
 * {@code WRITE}, {@code EXEC SQL} other than {@code INCLUDE}) and {@code %} directives are
 * omitted. Deterministic: the output depends only on the scanned structure.
 *
 * <p>Supports {@code .pli}/{@code .pl1} (case-insensitive). On a scan failure
 * {@link #skeletonize} returns {@code ""} (never throws).
 */
public class PliSourceSkeletonizer implements SourceSkeletonizer {

    private static final Set<String> SUPPORTED_ENDINGS = Set.of("pli", "pl1");

    /** A level-1 record declaration. */
    private static final Pattern DCL1 = Pattern.compile("^DCL\\s+1\\s+", Pattern.CASE_INSENSITIVE);

    private final PliSourceReader reader = new PliSourceReader();
    private final PliStructureScanner scanner = new PliStructureScanner();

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
            PliSource source = reader.read(sourceFile);
            PliFileModel model = scanner.scan(sourceFile);
            return buildSkeleton(source, model);
        } catch (Exception e) {
            return "";
        }
    }

    private String buildSkeleton(PliSource source, PliFileModel model) {
        StringBuilder sb = new StringBuilder();

        List<PliProcedure> all = new ArrayList<>();
        collect(model.procedures(), all);
        all.sort(Comparator.comparingInt(PliProcedure::fromLine));
        for (PliProcedure proc : all) {
            sb.append("* procedure ").append(proc.qualifiedName()).append('\n');
            String signature = signatureText(source, proc.fromLine());
            if (!signature.isEmpty()) {
                sb.append(signature).append('\n');
            }
        }

        List<String> dcl1 = new ArrayList<>();
        for (PliStatement s : source.statements()) {
            if (DCL1.matcher(s.text()).find()) {
                dcl1.add(s.text().strip());
            }
        }
        if (!dcl1.isEmpty()) {
            sb.append("* declarations\n");
            for (String d : dcl1) {
                sb.append(d).append('\n');
            }
        }
        return sb.toString();
    }

    /** The (comment-stripped, collapsed) statement that starts at {@code fromLine}, stripped. */
    private static String signatureText(PliSource source, int fromLine) {
        for (PliStatement s : source.statements()) {
            if (s.fromLine() == fromLine) {
                return s.text().strip();
            }
        }
        return "";
    }

    private static void collect(List<PliProcedure> procs, List<PliProcedure> out) {
        for (PliProcedure p : procs) {
            out.add(p);
            collect(p.procedures(), out);
        }
    }

    private static String normalizeEnding(String ending) {
        String normalized = ending == null ? "" : ending.toLowerCase(Locale.ROOT);
        return normalized.startsWith(".") ? normalized.substring(1) : normalized;
    }
}
