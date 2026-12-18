package de.spraener.prjxp.lpjcl.syntax;

import de.spraener.prjxp.lpjcl.JclMemberIds;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans a JCL file into a {@link JclFileModel}: containers (jobs/procs), their steps,
 * the {@code SET} symbols and the {@code INCLUDE} members.
 *
 * <p>Structure rules:
 * <ul>
 *   <li>{@code JOB} starts a job container (name = label upper-cased, fallback file base);</li>
 *   <li>{@code PROC} starts a proc container (ended by {@code PEND});</li>
 *   <li>{@code EXEC} starts a step (name = label upper-cased, fallback {@code STEP<n>});
 *       its {@code PGM=}/{@code PROC=} parameters are parsed (case-insensitive keyword,
 *       value upper-cased);</li>
 *   <li>{@code DD} belongs to the current step (a DD before the first {@code EXEC} is
 *       container-level and ignored by the step model);</li>
 *   <li>a step's range runs to the last physical line before the next statement that starts
 *       a new step/container/{@code PEND}, or EOF — including trailing {@code DD} lines and
 *       inline SYSIN payload;</li>
 *   <li>{@code SET name=value} and {@code INCLUDE MEMBER=name} are collected in file order
 *       with their statement line, so the graph can scope {@code SET} symbols to their
 *       container.</li>
 * </ul>
 *
 * <p>Multiple containers per file are allowed. On a read failure an empty model is returned
 * (never throws).
 */
public final class JclStructureScanner {

    /** {@code PGM=}/{@code PROC=} parameter; the value character class includes {@code &} so symbolic values are captured. */
    private static final Pattern PARAM = Pattern.compile(
            "(?i)\\b(PGM|PROC)\\s*=\\s*([A-Z0-9@#$._&-]+)");
    private static final Pattern SET_NAME_VALUE = Pattern.compile(
            "^\\s*([A-Z0-9@#$._-]+)\\s*=\\s*(.*)$", Pattern.CASE_INSENSITIVE);
    private static final Pattern INCLUDE_MEMBER = Pattern.compile(
            "(?i)\\bMEMBER\\s*=\\s*([A-Z0-9@#$._-]+)");

    public JclFileModel scan(File f) {
        JclSource source;
        try {
            source = new JclSourceReader().read(f);
        } catch (IOException e) {
            return new JclFileModel(new String[0], List.of(), List.of(), List.of());
        }
        String[] rawLines = source.rawLines();
        String fileBase = JclMemberIds.fileBase(f);
        int totalLines = rawLines.length;

        List<ContainerBuf> containerBufs = new ArrayList<>();
        List<JclSet> sets = new ArrayList<>();
        List<JclInclude> includes = new ArrayList<>();

        ContainerBuf currentContainer = null;
        StepBuf currentStep = null;

        for (JclStatement stmt : source.statements()) {
            String op = stmt.operation();
            // PEND is conventionally written in the label position (//PEND); recognise it there
            if (op.isEmpty() && "PEND".equalsIgnoreCase(stmt.label())) {
                op = "PEND";
            }
            if (op.isEmpty()) {
                continue;
            }
            int from = stmt.fromLine();
            switch (op) {
                case "JOB" -> {
                    closeStep(currentStep, from);
                    closeContainer(currentContainer, from);
                    currentContainer = new ContainerBuf(nameOr(stmt.label(), fileBase), false, from);
                    currentStep = null;
                    containerBufs.add(currentContainer);
                }
                case "PROC" -> {
                    closeStep(currentStep, from);
                    closeContainer(currentContainer, from);
                    currentContainer = new ContainerBuf(nameOr(stmt.label(), fileBase), true, from);
                    currentStep = null;
                    containerBufs.add(currentContainer);
                }
                case "PEND" -> {
                    closeStep(currentStep, from);
                    if (currentContainer != null && currentContainer.proc) {
                        currentContainer.toLine = from; // PEND ends the proc container
                    }
                    currentStep = null;
                    currentContainer = null;
                }
                case "EXEC" -> {
                    if (currentContainer == null) {
                        // an EXEC outside any JOB/PROC: keep it in an implicit container
                        currentContainer = new ContainerBuf(fileBase, false, from);
                        containerBufs.add(currentContainer);
                    }
                    closeStep(currentStep, from);
                    String stepName = nameOr(stmt.label(), "STEP" + (currentContainer.steps.size() + 1));
                    currentStep = new StepBuf(stepName,
                            parseParam(stmt.operands(), "PGM"),
                            parseParam(stmt.operands(), "PROC"), from);
                    currentContainer.steps.add(currentStep);
                }
                case "DD" -> {
                    if (currentStep != null) {
                        String ddName = nameOr(stmt.label(), "DD");
                        currentStep.dds.add(new JclDd(ddName, stmt.operands(), from, stmt.toLine()));
                    }
                    // a DD before the first EXEC is container-level: ignored by the step model
                }
                case "SET" -> {
                    Matcher m = SET_NAME_VALUE.matcher(stmt.operands());
                    if (m.matches()) {
                        sets.add(new JclSet(
                                m.group(1).toUpperCase(Locale.ROOT),
                                m.group(2).trim().toUpperCase(Locale.ROOT), from));
                    }
                }
                case "INCLUDE" -> {
                    Matcher m = INCLUDE_MEMBER.matcher(stmt.operands());
                    if (m.find()) {
                        includes.add(new JclInclude(m.group(1).toUpperCase(Locale.ROOT), from));
                    }
                }
                default -> {
                    // IF/THEN/ELSE/ENDIF/OUTPUT/EXPORT/COMMENT/NULL: no structural action
                }
            }
        }
        closeStep(currentStep, totalLines);
        closeContainer(currentContainer, totalLines);

        List<JclContainer> containers = new ArrayList<>(containerBufs.size());
        for (ContainerBuf buf : containerBufs) {
            List<JclStep> steps = new ArrayList<>(buf.steps.size());
            for (StepBuf s : buf.steps) {
                steps.add(new JclStep(s.name, s.program, s.proc, s.fromLine, s.toLine,
                        List.copyOf(s.dds)));
            }
            containers.add(new JclContainer(buf.name, buf.proc, buf.fromLine, buf.toLine, steps));
        }
        return new JclFileModel(rawLines, List.copyOf(containers), List.copyOf(sets),
                List.copyOf(includes));
    }

    /** The step's range ends on the line before the next step/container/PEND (or EOF). */
    private static void closeStep(StepBuf step, int nextFrom) {
        if (step != null) {
            step.toLine = nextFrom - 1;
        }
    }

    private static void closeContainer(ContainerBuf container, int nextFrom) {
        if (container != null) {
            container.toLine = nextFrom - 1;
        }
    }

    private static String nameOr(String label, String fallback) {
        return (label == null || label.isBlank()) ? fallback : label.toUpperCase(Locale.ROOT);
    }

    /**
     * Parses {@code KEY=value} from the operands (case-insensitive keyword); the value is
     * upper-cased. Returns {@code null} when the key is absent.
     */
    private static String parseParam(String operands, String key) {
        if (operands == null || operands.isEmpty()) {
            return null;
        }
        Matcher m = PARAM.matcher(operands);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase(key)) {
                return m.group(2).toUpperCase(Locale.ROOT);
            }
        }
        return null;
    }

    private static final class ContainerBuf {
        final String name;
        final boolean proc;
        final int fromLine;
        int toLine;
        final List<StepBuf> steps = new ArrayList<>();

        ContainerBuf(String name, boolean proc, int fromLine) {
            this.name = name;
            this.proc = proc;
            this.fromLine = fromLine;
            this.toLine = fromLine;
        }
    }

    private static final class StepBuf {
        final String name;
        final String program;
        final String proc;
        final int fromLine;
        int toLine;
        final List<JclDd> dds = new ArrayList<>();

        StepBuf(String name, String program, String proc, int fromLine) {
            this.name = name;
            this.program = program;
            this.proc = proc;
            this.fromLine = fromLine;
            this.toLine = fromLine;
        }
    }
}
