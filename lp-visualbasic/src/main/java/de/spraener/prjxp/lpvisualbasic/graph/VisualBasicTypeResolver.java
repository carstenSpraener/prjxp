package de.spraener.prjxp.lpvisualbasic.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Resolves raw Visual Basic type texts to in-project type node ids.
 *
 * <p>Resolution is deliberately conservative: a reference that is unresolvable (framework
 * types, {@code .NET} base types, cross-language types) or ambiguous (several in-project
 * types share the simple name) yields <em>no</em> id — never a guessed one.
 */
public final class VisualBasicTypeResolver {

    private static final Logger log = Logger.getLogger(VisualBasicTypeResolver.class.getName());
    private static final int MAX_SUPER_DEPTH = 32;

    private final VisualBasicSymbolIndex index;

    public VisualBasicTypeResolver(VisualBasicSymbolIndex index) {
        this.index = index;
    }

    /**
     * The in-project type id for the raw text, or empty when unresolvable/ambiguous.
     *
     * <p>Algorithm: parse the text; an exact node-id match or an id ending in
     * {@code "." + simpleName} wins when unique; otherwise the simple-name index decides —
     * exactly one entry resolves, more than one is ambiguous.
     */
    public Optional<String> resolveTypeId(String rawTypeText) {
        VisualBasicTypeRef ref = VisualBasicTypeRef.parse(rawTypeText);
        if (ref.simpleName() == null) {
            return Optional.empty();
        }
        String simpleName = ref.simpleName();

        Set<String> candidates = new LinkedHashSet<>();
        if (index.typeById(simpleName).isPresent()) {
            candidates.add(simpleName);
        }
        for (VisualBasicTypeEntry entry : index.types()) {
            String id = entry.type().id();
            if (id.endsWith("." + simpleName)) {
                candidates.add(id);
            }
        }
        if (candidates.size() == 1) {
            return Optional.of(candidates.iterator().next());
        }
        if (candidates.size() > 1) {
            log.fine("Type reference " + simpleName + " matches " + candidates.size() + " node ids; falling back to the simple name");
        }

        List<VisualBasicTypeEntry> byName = index.typesBySimpleName().get(simpleName.toLowerCase(Locale.ROOT));
        if (byName == null || byName.isEmpty()) {
            return Optional.empty();
        }
        if (byName.size() == 1) {
            return Optional.of(byName.get(0).type().id());
        }
        log.fine("Ambiguous type name " + simpleName + " (" + byName.size() + " in-project types); no edge");
        return Optional.empty();
    }

    /**
     * The supertype ids of the given type, following {@code Inherits} transitively.
     *
     * <p>Deterministic breadth-first order (direct supertypes first); terminates on cycles
     * (visited set) and on unresolvable links, and never descends deeper than
     * {@value #MAX_SUPER_DEPTH}.
     */
    public List<String> superTypeIds(String typeId) {
        List<String> result = new ArrayList<>();
        if (typeId == null) {
            return result;
        }
        Set<String> visited = new HashSet<>();
        visited.add(typeId);
        Deque<String> queue = new ArrayDeque<>();
        queue.add(typeId);
        int depth = 0;
        while (!queue.isEmpty()) {
            int levelSize = queue.size();
            if (depth >= MAX_SUPER_DEPTH) {
                break;
            }
            for (int i = 0; i < levelSize; i++) {
                String current = queue.poll();
                index.typeById(current).ifPresent(entry -> {
                    for (String raw : entry.type().inherits()) {
                        String supertype = resolveTypeId(raw).orElse(null);
                        if (supertype != null && visited.add(supertype)) {
                            result.add(supertype);
                            queue.add(supertype);
                        }
                    }
                });
            }
            depth++;
        }
        return result;
    }
}
