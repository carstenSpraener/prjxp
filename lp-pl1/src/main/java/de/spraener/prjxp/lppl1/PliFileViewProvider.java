package de.spraener.prjxp.lppl1;

import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.reader.FileViewProvider;
import de.spraener.prjxp.common.reader.ReaderSupport;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * Renders the complete source view of one PL/I file from its combined index units.
 *
 * <p>PL/I frames ({@code header}, top-level {@code procedure}) contain only the lines
 * <em>outside</em> their members, and members (nested {@code procedure}, {@code label}) own
 * their exact line ranges. This provider splices the member bodies back into the frame by
 * <b>line range</b> (a recursive merge, no string matching): walking the frame's lines with a
 * running file-line cursor, a member is emitted at the point the cursor reaches its
 * {@code fromLine} and the cursor jumps past its {@code toLine}. Nested procedures are rendered
 * recursively so their labels are spliced into them. Because frames and members tile the file
 * without duplication, every source line appears exactly once.
 *
 * <p>The rendered text is a <em>document view</em> (a {@code ##} heading and a {@code ```pli}
 * fence per unit), not the raw file.
 */
public class PliFileViewProvider implements FileViewProvider {

    public static final String MIME = "text/x-pl1-code";

    private static final String SECTION_KEY = PliCodeSection.METADATA_KEY;

    @Override
    public String mimeType() {
        return MIME;
    }

    @Override
    public String language() {
        return "pli";
    }

    @Override
    public String render(List<PxChunk> units) {
        if (units == null || units.isEmpty()) {
            return "";
        }
        List<PxChunk> frames = sortByFromLine(units, PliFileViewProvider::isFrame);
        List<PxChunk> members = sortByFromLine(units, PliFileViewProvider::isMember);

        if (frames.isEmpty()) {
            return joinAllUnits(units);
        }

        StringBuilder result = new StringBuilder();
        Set<String> placed = new HashSet<>();
        for (PxChunk frame : frames) {
            result.append(renderUnit(frame, members, placed));
        }
        // orphan members (their parent frame is not among the units): never drop content
        for (PxChunk member : members) {
            if (!placed.contains(member.getId())) {
                result.append("## ").append(member.getId()).append("\n\n```pli\n")
                        .append(member.getContent()).append("```\n");
            }
        }
        return result.toString();
    }

    /**
     * Renders one unit (frame or member) recursively: its own content lines with its direct
     * children spliced in by line range, wrapped in a heading and a {@code ```pli} fence.
     * Spliced units are recorded in {@code placed} so they are not emitted again as orphans.
     */
    private String renderUnit(PxChunk unit, List<PxChunk> members, Set<String> placed) {
        int cursor = ReaderSupport.parseLine(unit.getFromLine()); // 1-based file line
        List<String> lines = contentLines(unit);
        List<PxChunk> children = directChildren(unit, members);

        List<String> out = new ArrayList<>(lines.size() + children.size());
        int i = 0;
        int j = 0;
        while (i < lines.size()) {
            while (j < children.size() && fromLine(children.get(j)) <= cursor) {
                PxChunk child = children.get(j);
                placed.add(child.getId());
                out.add(renderUnit(child, members, placed));
                cursor = Math.max(cursor, ReaderSupport.parseLine(child.getToLine()) + 1);
                j++;
            }
            out.add(lines.get(i));
            i++;
            cursor++;
        }
        // defensive: children that start after the frame's last line are still emitted
        while (j < children.size()) {
            PxChunk child = children.get(j);
            placed.add(child.getId());
            out.add(renderUnit(child, members, placed));
            j++;
        }

        return "## " + unit.getId() + "\n\n```pli\n" + String.join("\n", out) + "\n```\n";
    }

    /** The unit's content as lines: split on {@code \n}, dropping the final empty element of a trailing newline. */
    private static List<String> contentLines(PxChunk unit) {
        String content = unit.getContent() == null ? "" : unit.getContent();
        String[] parts = content.split("\n", -1);
        if (parts.length > 0 && parts[parts.length - 1].isEmpty()) {
            parts = Arrays.copyOf(parts, parts.length - 1);
        }
        return Arrays.asList(parts);
    }

    /** Members owned by {@code unit}: parent equals its id, or the id is a dotted child. Sorted by fromLine. */
    private static List<PxChunk> directChildren(PxChunk unit, List<PxChunk> members) {
        String id = unit.getId();
        List<PxChunk> children = new ArrayList<>();
        for (PxChunk m : members) {
            boolean owned = id.equals(m.getParent())
                    || (m.getId() != null && m.getId().length() > id.length() && m.getId().startsWith(id + "."));
            if (owned) {
                children.add(m);
            }
        }
        children.sort(Comparator.comparingInt(PliFileViewProvider::fromLine));
        return children;
    }

    private static int fromLine(PxChunk unit) {
        return ReaderSupport.parseLine(unit.getFromLine());
    }

    /** Units matching {@code predicate}, sorted by fromLine. */
    private static List<PxChunk> sortByFromLine(List<PxChunk> units, Predicate<PxChunk> predicate) {
        List<PxChunk> result = new ArrayList<>();
        for (PxChunk unit : units) {
            if (predicate.test(unit)) {
                result.add(unit);
            }
        }
        result.sort(Comparator.comparingInt(PliFileViewProvider::fromLine));
        return result;
    }

    /** Degraded fallback (no frames): all unit contents in fromLine order, joined by a newline. */
    private static String joinAllUnits(List<PxChunk> units) {
        StringBuilder fallback = new StringBuilder();
        units.stream()
                .sorted(Comparator.comparingInt(PliFileViewProvider::fromLine))
                .forEach(u -> {
                    if (fallback.length() > 0) {
                        fallback.append('\n');
                    }
                    fallback.append(u.getContent());
                });
        return fallback.toString();
    }

    // ------------------------------------------------------------------
    // Section classification
    // ------------------------------------------------------------------

    private static String sectionOf(PxChunk unit) {
        Map<String, String> metadata = unit.getMetadata();
        return metadata == null ? null : metadata.get(SECTION_KEY);
    }

    /** A frame: a {@code header} or a top-level {@code procedure} (no parent). */
    private static boolean isFrame(PxChunk unit) {
        String section = sectionOf(unit);
        if (PliCodeSection.HEADER.getName().equals(section)) {
            return true;
        }
        return PliCodeSection.PROCEDURE.getName().equals(section) && unit.getParent() == null;
    }

    /** A member: a nested {@code procedure} (has a parent) or a {@code label}. */
    private static boolean isMember(PxChunk unit) {
        String section = sectionOf(unit);
        if (PliCodeSection.LABEL.getName().equals(section)) {
            return true;
        }
        return PliCodeSection.PROCEDURE.getName().equals(section) && unit.getParent() != null;
    }
}
