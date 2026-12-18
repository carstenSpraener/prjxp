package de.spraener.prjxp.lppl1.syntax;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Scans a PL/I source file into a {@link PliFileModel} shared by the chunker and the graph
 * builder.
 *
 * <p>All matching is case-insensitive and operates on the trimmed statement text. All line
 * numbers are 0-based physical lines.
 *
 * <p>Procedures: a start is {@code NAME: PROCEDURE} or {@code NAME: PROC}; a procedure is
 * nested when its start line lies strictly inside another procedure's range (the tree is built
 * by containment). A top-level procedure tiles the file: it ends at the line before the next
 * top-level procedure start, or at EOF. A nested procedure ends at its own {@code END name;}.
 * Labels are per procedure (nested procedures excluded): a {@code NAME:} statement whose name
 * is not a reserved word; a label ends before the next label, before a directly nested
 * procedure, or before the procedure end.
 *
 * <p>Known limits: {@code END;} closes blocks, so only {@code END <procname>;} closes a
 * procedure; a procedure whose {@code END} label is misspelled is extended to the next
 * top-level procedure (or EOF).
 */
public final class PliStructureScanner {

    private static final Pattern PROC_START = Pattern.compile(
            "^([A-Z0-9@#$_]+)\\s*:\\s*(?:PROCEDURE|PROC)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LABEL = Pattern.compile(
            "^([A-Z0-9@#$_]+)\\s*:", Pattern.CASE_INSENSITIVE);
    private static final Pattern INCLUDE = Pattern.compile(
            "(?:%INCLUDE|EXEC\\s+SQL\\s+INCLUDE)\\s+['\"]?([A-Z0-9@#$_]+)['\"]?",
            Pattern.CASE_INSENSITIVE);

    /** Names that never introduce a label (reserved words / block keywords). */
    private static final Set<String> LABEL_EXCLUDED = Set.of("DCL", "END", "IF", "ELSE", "DO");

    private final PliSourceReader reader = new PliSourceReader();

    public PliFileModel scan(File f) {
        PliSource source;
        try {
            source = reader.read(f);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        String[] lines = PliSourceReader.stripTrailingEmpty(source.rawLines());
        List<PliStatement> statements = source.statements();

        // 1. every procedure start with its natural range (own END line, or last statement)
        List<ProcInfo> all = new ArrayList<>();
        for (PliStatement s : statements) {
            Matcher m = PROC_START.matcher(s.text());
            if (m.find()) {
                String name = m.group(1).toUpperCase(Locale.ROOT);
                all.add(new ProcInfo(name, s.fromLine(), findEnd(name, s, statements)));
            }
        }
        // 2. parent by containment (innermost containing procedure)
        for (ProcInfo info : all) {
            info.parent = enclosingParent(info, all);
        }

        // 3. top-level procedures tile the file: end before the next top-level start, or EOF
        int lastLine = lines.length - 1;
        List<ProcInfo> topLevel = new ArrayList<>();
        for (ProcInfo info : all) {
            if (info.parent == null) {
                topLevel.add(info);
            }
        }
        List<PliProcedure> procedures = new ArrayList<>();
        for (int i = 0; i < topLevel.size(); i++) {
            ProcInfo info = topLevel.get(i);
            int toLine = i + 1 < topLevel.size()
                    ? topLevel.get(i + 1).fromLine() - 1
                    : lastLine;
            toLine = Math.max(info.fromLine(), Math.min(toLine, lastLine));
            procedures.add(buildProcedure(info, toLine, null, all, statements));
        }

        // 4. file-wide includes
        List<PliInclude> includes = new ArrayList<>();
        for (PliStatement s : statements) {
            Matcher m = INCLUDE.matcher(s.text());
            if (m.find()) {
                includes.add(new PliInclude(m.group(1).toUpperCase(Locale.ROOT), s.fromLine()));
            }
        }
        return new PliFileModel(lines, procedures, includes);
    }

    /**
     * The first following statement matching {@code END <name>;}, or the last statement's
     * {@code toLine} when the end is missing (tolerant, never throws).
     */
    private static int findEnd(String name, PliStatement start, List<PliStatement> statements) {
        Pattern end = Pattern.compile(
                "^END\\s+" + Pattern.quote(name) + "\\s*;$", Pattern.CASE_INSENSITIVE);
        int lastToLine = statements.isEmpty() ? start.toLine()
                : statements.get(statements.size() - 1).toLine();
        for (PliStatement s : statements) {
            if (s.fromLine() <= start.fromLine()) {
                continue;
            }
            if (end.matcher(s.text()).find()) {
                return s.toLine();
            }
        }
        return lastToLine;
    }

    /**
     * The innermost procedure whose range strictly contains {@code info}'s start line, or
     * {@code null} when {@code info} is top-level.
     */
    private static ProcInfo enclosingParent(ProcInfo info, List<ProcInfo> all) {
        ProcInfo best = null;
        for (ProcInfo other : all) {
            if (other == info) {
                continue;
            }
            if (other.fromLine() < info.fromLine() && info.fromLine() <= other.toLine()) {
                if (best == null || range(other) < range(best)) {
                    best = other;
                }
            }
        }
        return best;
    }

    private static int range(ProcInfo p) {
        return p.toLine() - p.fromLine();
    }

    /**
     * Builds a {@link PliProcedure} (and its directly nested procedures and labels) for
     * {@code info}, whose effective range is {@code [info.fromLine(), toLine]}. Directly nested
     * procedures are those whose containing parent is {@code info}.
     */
    private PliProcedure buildProcedure(ProcInfo info, int toLine, String parentQualified,
                                        List<ProcInfo> all, List<PliStatement> statements) {
        String qualified = parentQualified == null
                ? info.name()
                : parentQualified + "." + info.name();

        List<ProcInfo> children = new ArrayList<>();
        for (ProcInfo other : all) {
            if (other.parent == info && other.fromLine() > info.fromLine()
                    && other.fromLine() <= toLine) {
                children.add(other);
            }
        }
        children.sort(Comparator.comparingInt(ProcInfo::fromLine));

        List<PliProcedure> childProcs = new ArrayList<>();
        for (ProcInfo child : children) {
            int childTo = Math.max(child.fromLine(), Math.min(child.toLine(), toLine));
            childProcs.add(buildProcedure(child, childTo, qualified, all, statements));
        }

        List<PliLabel> labels = scanLabels(info.fromLine(), toLine, childProcs, statements);

        return new PliProcedure(info.name(), qualified, parentQualified,
                info.fromLine(), toLine, childProcs, labels);
    }

    /**
     * Labels owned directly by the procedure: {@code NAME:} statements inside
     * {@code [fromLine, toLine]} that are not inside a directly nested procedure and whose
     * name is not reserved. A label ends before the next label, before a directly nested
     * procedure, or before the procedure end.
     */
    private static List<PliLabel> scanLabels(int fromLine, int toLine,
                                             List<PliProcedure> nested,
                                             List<PliStatement> statements) {
        // Boundaries in line order: label starts (named) and directly nested procedure starts
        // (unnamed). A label ends before the next boundary or before the procedure end.
        List<Boundary> boundaries = new ArrayList<>();
        for (PliStatement s : statements) {
            if (s.fromLine() < fromLine || s.fromLine() > toLine) {
                continue;
            }
            if (insideNested(s.fromLine(), nested)) {
                continue; // nested procedure ranges are not label territory
            }
            Matcher m = LABEL.matcher(s.text());
            boolean isLabel = m.find()
                    && !LABEL_EXCLUDED.contains(m.group(1).toUpperCase(Locale.ROOT))
                    && !PROC_START.matcher(s.text()).find();
            if (isLabel) {
                boundaries.add(new Boundary(s.fromLine(), m.group(1).toUpperCase(Locale.ROOT)));
            }
        }
        for (PliProcedure p : nested) {
            if (p.fromLine() > fromLine && p.fromLine() <= toLine) {
                boundaries.add(new Boundary(p.fromLine(), null));
            }
        }
        boundaries.sort(Comparator.comparingInt(Boundary::line));

        List<PliLabel> labels = new ArrayList<>();
        for (int i = 0; i < boundaries.size(); i++) {
            Boundary b = boundaries.get(i);
            if (b.labelName() == null) {
                continue; // a nested procedure start, not a label
            }
            int to = toLine;
            for (int j = i + 1; j < boundaries.size(); j++) {
                to = boundaries.get(j).line() - 1;
                break;
            }
            labels.add(new PliLabel(b.labelName(), b.line(), Math.min(to, toLine)));
        }
        return labels;
    }

    private static boolean insideNested(int line, List<PliProcedure> nested) {
        for (PliProcedure p : nested) {
            if (p.fromLine() <= line && line <= p.toLine()) {
                return true;
            }
        }
        return false;
    }

    /** A detected procedure start: upper-cased name, its natural range, and its parent. */
    private static final class ProcInfo {
        final String name;
        final int fromLine;
        final int toLine;
        ProcInfo parent;

        ProcInfo(String name, int fromLine, int toLine) {
            this.name = name;
            this.fromLine = fromLine;
            this.toLine = toLine;
        }

        String name() {
            return name;
        }

        int fromLine() {
            return fromLine;
        }

        int toLine() {
            return toLine;
        }
    }

    /** A label start (named) or a directly nested procedure start ({@code labelName == null}). */
    private record Boundary(int line, String labelName) {
    }
}
