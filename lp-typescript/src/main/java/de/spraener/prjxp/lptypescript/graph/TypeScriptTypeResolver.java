package de.spraener.prjxp.lptypescript.graph;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Logger;

/**
 * Resolves raw TypeScript type texts to in-project type node ids.
 *
 * <p>Resolution is deliberately conservative: a reference that is unresolvable (framework
 * types, primitives, external modules) or ambiguous (several in-project types share the
 * simple name) yields <em>no</em> id — never a guessed one.
 *
 * <p>Order (precision first; the first stage that yields exactly one hit wins):
 * <ol>
 *   <li>the text is exactly an existing type id;</li>
 *   <li>an import of the referencing file for the base name (or the qualifier as a
 *       namespace import);</li>
 *   <li>the same file: {@code <moduleOf(fromRelFile)>.<baseName>} exists;</li>
 *   <li>exactly one in-project type with this simple name.</li>
 * </ol>
 */
public final class TypeScriptTypeResolver {

    private static final Logger log = Logger.getLogger(TypeScriptTypeResolver.class.getName());
    private static final int MAX_SUPER_DEPTH = 32;

    private final TypeScriptSymbolIndex index;
    private final TypeScriptImportIndex importIndex;

    public TypeScriptTypeResolver(TypeScriptSymbolIndex index, TypeScriptImportIndex importIndex) {
        this.index = index;
        this.importIndex = importIndex;
    }

    /**
     * The in-project type id for the raw text as used in the given file, or empty when
     * unresolvable or ambiguous.
     */
    public Optional<String> resolve(String rawTypeText, String fromRelFile) {
        if (rawTypeText == null) {
            return Optional.empty();
        }
        String text = rawTypeText.trim();
        if (text.isEmpty()) {
            return Optional.empty();
        }

        // 1. exact type id
        if (index.typeById(text).isPresent()) {
            return Optional.of(text);
        }

        List<TypeScriptTypeRef> refs = TypeScriptTypeRef.parse(text);
        if (refs.size() != 1) {
            return Optional.empty();   // a union/intersection cannot resolve to one type
        }
        TypeScriptTypeRef ref = refs.get(0);
        String baseName = ref.baseName();
        if (baseName == null || baseName.isEmpty()) {
            return Optional.empty();
        }

        // 2. import of the referencing file
        Set<String> candidates = new LinkedHashSet<>();
        if (fromRelFile != null) {
            importIndex.resolveLocal(fromRelFile, baseName).ifPresent(candidates::add);
            if (ref.qualifier() != null) {
                for (String id : importIndex.typesOfModule(fromRelFile, ref.qualifier())) {
                    if (simpleNameOf(id).equals(baseName)) {
                        candidates.add(id);
                    }
                }
            }
        }
        if (candidates.size() == 1) {
            return Optional.of(candidates.iterator().next());
        }
        if (candidates.size() > 1) {
            log.fine("Type reference " + baseName + " in " + fromRelFile
                    + " matches " + candidates.size() + " imported types");
        }

        // 3. same file
        if (fromRelFile != null) {
            String sameFileId = moduleOf(fromRelFile) + "." + baseName;
            if (index.typeById(sameFileId).isPresent()) {
                return Optional.of(sameFileId);
            }
        }

        // 4. project-wide unique simple name
        List<TypeScriptTypeEntry> byName = index.typesBySimpleName(baseName);
        if (byName.size() == 1) {
            return Optional.of(byName.get(0).type().id());
        }
        if (byName.size() > 1) {
            log.fine("Ambiguous type name " + baseName + " (" + byName.size()
                    + " in-project types); no edge");
        }
        return Optional.empty();
    }

    /**
     * The supertype ids of the given type, following {@code extends} transitively.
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
                    for (String raw : entry.type().extendsTypes()) {
                        String supertype = resolve(raw, entry.relFile()).orElse(null);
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

    /** The declared name of a type id (the segment after the last dot). */
    private static String simpleNameOf(String typeId) {
        int dot = typeId.lastIndexOf('.');
        return dot >= 0 ? typeId.substring(dot + 1) : typeId;
    }

    /** The base module name of a project-relative file (base name without ".ts"). */
    private static String moduleOf(String relFile) {
        int slash = relFile.lastIndexOf('/');
        String base = slash >= 0 ? relFile.substring(slash + 1) : relFile;
        if (base.endsWith(".ts")) {
            base = base.substring(0, base.length() - 3);
        }
        return base;
    }
}
