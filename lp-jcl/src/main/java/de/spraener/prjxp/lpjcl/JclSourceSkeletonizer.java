package de.spraener.prjxp.lpjcl;

import de.spraener.prjxp.common.reader.SourceSkeletonizer;
import de.spraener.prjxp.lpjcl.syntax.JclContainer;
import de.spraener.prjxp.lpjcl.syntax.JclDd;
import de.spraener.prjxp.lpjcl.syntax.JclFileModel;
import de.spraener.prjxp.lpjcl.syntax.JclStep;
import de.spraener.prjxp.lpjcl.syntax.JclStructureScanner;

import java.io.File;
import java.util.Locale;
import java.util.Set;

/**
 * Reduces a JCL file to its structure for docpipe:
 *
 * <pre>
 * * job BNKSTMTC
 * //BNKCSTMT EXEC PGM=IKJEFT01,DYNAMNBR=20
 * //SYSTSIN DD
 * //SYSPRINT DD
 * </pre>
 *
 * <ul>
 *   <li>one {@code * job|proc <name>} line per container;</li>
 *   <li>one line per step: the {@code EXEC} statement text (the step's first raw line,
 *       stripped);</li>
 *   <li>one line per {@code DD}: {@code //<DDNAME> DD} (the label and the {@code DD} keyword,
 *       no operands);</li>
 *   <li>no {@code SET}/{@code IF}/{@code INCLUDE}/payload lines.</li>
 * </ul>
 *
 * <p>Deterministic: the output depends only on the scanned structure. Supports
 * {@code .jcl}/{@code .prc}/{@code .proc} (case-insensitive). On a scan failure
 * {@link #skeletonize} returns {@code ""} (never throws).
 */
public class JclSourceSkeletonizer implements SourceSkeletonizer {

    private static final Set<String> SUPPORTED_ENDINGS = Set.of("jcl", "prc", "proc");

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
            JclFileModel model = new JclStructureScanner().scan(sourceFile);
            return buildSkeleton(model);
        } catch (Exception e) {
            return "";
        }
    }

    private String buildSkeleton(JclFileModel model) {
        String[] rawLines = model.rawLines();
        StringBuilder sb = new StringBuilder();
        for (JclContainer container : model.containers()) {
            sb.append("* ").append(container.proc() ? "proc" : "job")
                    .append(' ').append(container.name()).append('\n');
            for (JclStep step : container.steps()) {
                sb.append(rawLineAt(rawLines, step.fromLine())).append('\n');
                for (JclDd dd : step.dds()) {
                    sb.append("//").append(dd.name()).append(" DD\n");
                }
            }
        }
        return sb.toString();
    }

    /** The step's first raw line (the {@code EXEC} statement), stripped. */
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
