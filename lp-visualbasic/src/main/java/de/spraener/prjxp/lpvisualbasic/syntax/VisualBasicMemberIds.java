package de.spraener.prjxp.lpvisualbasic.syntax;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The single source of truth for the id text, shared by the chunker and the graph builder.
 */
public final class VisualBasicMemberIds {

    private VisualBasicMemberIds() {
    }

    /**
     * The idName of every member: the bare name, or {@code name + ".overloadN"} (1-based, file order).
     *
     * <p>Members are grouped case-insensitively ({@link Locale#ROOT}); only groups with more than
     * one member get the overload suffix, assigned in declaration order.
     */
    public static List<String> idNames(List<String> rawNames) {
        Map<String, Long> totalsByName = new HashMap<>();
        for (String name : rawNames) {
            totalsByName.merge(name.toLowerCase(Locale.ROOT), 1L, Long::sum);
        }

        Map<String, Integer> overloadIndexByName = new HashMap<>();
        List<String> result = new ArrayList<>(rawNames.size());
        for (String name : rawNames) {
            String normalizedName = name.toLowerCase(Locale.ROOT);
            if (totalsByName.get(normalizedName) > 1) {
                int overloadIndex = overloadIndexByName.merge(normalizedName, 1, Integer::sum);
                result.add(name + ".overload" + overloadIndex);
            } else {
                result.add(name);
            }
        }
        return result;
    }

    /** The parentId for the given module and container name (the container may be {@code null}). */
    public static String parentId(String moduleName, String containerName) {
        return containerName == null ? moduleName : moduleName + "." + containerName;
    }
}
