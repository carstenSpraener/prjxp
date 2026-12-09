package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptImport;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptType;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The project-wide import index of a TypeScript run: which module each import path resolves
 * to, and which local name maps to which in-project type.
 * <p>
 * Module key = the source file's {@code relFile} without its extension, with {@code /}
 * separators. A relative module path ({@code ./}, {@code ../}) is resolved against the
 * importing file's directory; non-relative paths ({@code react}, {@code @angular/core},
 * {@code node:fs}) are never resolved (boundary Q9).
 * <p>
 * Imports are used for type resolution only — they never produce an {@code IMPORT} edge.
 */
public final class TypeScriptImportIndex {

    private static final String[] EXTENSIONS = {".ts", ".tsx", ".js", ".mjs", ".cjs"};

    private final Map<String, TypeScriptSourceFile> sourceByModuleKey;
    private final Map<String, List<String>> typeIdsByModuleKey;
    private final Map<String, List<TypeScriptImport>> importsByRelFile;
    private final Set<String> allTypeIds;

    private TypeScriptImportIndex(Map<String, TypeScriptSourceFile> sourceByModuleKey,
                                  Map<String, List<String>> typeIdsByModuleKey,
                                  Map<String, List<TypeScriptImport>> importsByRelFile,
                                  Set<String> allTypeIds) {
        this.sourceByModuleKey = Collections.unmodifiableMap(sourceByModuleKey);
        this.typeIdsByModuleKey = Collections.unmodifiableMap(typeIdsByModuleKey);
        this.importsByRelFile = Collections.unmodifiableMap(importsByRelFile);
        this.allTypeIds = Collections.unmodifiableSet(allTypeIds);
    }

    /**
     * Builds the index from the run's sources and the imports parsed in their models.
     *
     * @param sources    the scanned sources (in run order)
     * @param allImports the imports of all sources; entries with a {@code null}
     *                   {@code relFile} are ignored
     */
    public static TypeScriptImportIndex of(List<TypeScriptSourceFile> sources,
                                           List<TypeScriptImport> allImports) {
        Map<String, TypeScriptSourceFile> sourceByModuleKey = new LinkedHashMap<>();
        Map<String, List<String>> typeIdsByModuleKey = new LinkedHashMap<>();
        Set<String> allTypeIds = new LinkedHashSet<>();
        for (TypeScriptSourceFile src : sources) {
            String moduleKey = moduleKey(src.relFile());
            sourceByModuleKey.putIfAbsent(moduleKey, src);
            List<String> ids = typeIdsByModuleKey.computeIfAbsent(moduleKey, k -> new ArrayList<>());
            for (TypeScriptType type : src.model().types()) {
                ids.add(type.id());
                allTypeIds.add(type.id());
            }
        }
        Map<String, List<TypeScriptImport>> importsByRelFile = new LinkedHashMap<>();
        for (TypeScriptImport imp : allImports) {
            if (imp.relFile() == null) {
                continue;
            }
            importsByRelFile.computeIfAbsent(imp.relFile(), k -> new ArrayList<>()).add(imp);
        }
        return new TypeScriptImportIndex(sourceByModuleKey, typeIdsByModuleKey, importsByRelFile, allTypeIds);
    }

    /**
     * The target type id for a local name used in the given file, when it is unambiguous and
     * in-project.
     *
     * <p>Order: named imports ({@code <targetModule>.<importedName>}, only when that type
     * exists), then default imports ({@code <targetModule>.<localName>}; when that type does
     * not exist but the target file declares exactly one type, that one). A namespace local
     * is not a type name. Two imports providing the same local name to different types is
     * ambiguous and yields empty.
     */
    public Optional<String> resolveLocal(String relFile, String localName) {
        if (relFile == null || localName == null) {
            return Optional.empty();
        }
        Set<String> candidates = new LinkedHashSet<>();
        for (TypeScriptImport imp : importsByRelFile.getOrDefault(relFile, List.of())) {
            String targetModuleKey = resolveModulePath(relFile, imp.modulePath());
            if (targetModuleKey == null) {
                continue;   // external module or file not in the project
            }
            TypeScriptSourceFile target = sourceByModuleKey.get(targetModuleKey);
            if (target == null) {
                continue;
            }
            String targetModuleName = target.model().moduleName();

            String imported = imp.namedLocalToImported().get(localName);
            if (imported != null) {
                String id = targetModuleName + "." + imported;
                if (allTypeIds.contains(id)) {
                    candidates.add(id);
                }
            }
            if (imp.defaultLocal() != null && imp.defaultLocal().equals(localName)) {
                String id = targetModuleName + "." + localName;
                if (allTypeIds.contains(id)) {
                    candidates.add(id);
                } else {
                    List<String> types = typeIdsByModuleKey.get(targetModuleKey);
                    if (types != null && types.size() == 1) {
                        candidates.add(types.get(0));
                    }
                }
            }
        }
        return candidates.size() == 1 ? Optional.of(candidates.iterator().next()) : Optional.empty();
    }

    /**
     * {@code true} when the given local name is a namespace import ({@code * as NS}) of the
     * file, independent of whether the target module resolves or declares types.
     */
    public boolean isNamespaceImport(String relFile, String name) {
        if (relFile == null || name == null) {
            return false;
        }
        for (TypeScriptImport imp : importsByRelFile.getOrDefault(relFile, List.of())) {
            if (name.equals(imp.namespaceLocal())) {
                return true;
            }
        }
        return false;
    }

    /**
     * The ids of all types of the module imported under the given namespace local
     * ({@code * as NS}), for {@code ns.foo()} call resolution; empty when there is no such
     * import or the module does not resolve.
     */
    public List<String> typesOfModule(String relFile, String namespaceLocal) {
        if (relFile == null || namespaceLocal == null) {
            return List.of();
        }
        for (TypeScriptImport imp : importsByRelFile.getOrDefault(relFile, List.of())) {
            if (namespaceLocal.equals(imp.namespaceLocal())) {
                String targetModuleKey = resolveModulePath(relFile, imp.modulePath());
                if (targetModuleKey != null) {
                    return typeIdsByModuleKey.getOrDefault(targetModuleKey, List.of());
                }
            }
        }
        return List.of();
    }

    /**
     * The module key of the file a relative module path resolves to, or {@code null} when the
     * path is not relative or the target file is not part of the run.
     */
    private String resolveModulePath(String relFile, String modulePath) {
        if (modulePath == null || (!modulePath.startsWith("./") && !modulePath.startsWith("../"))) {
            return null;
        }
        int slash = relFile.lastIndexOf('/');
        String dir = slash >= 0 ? relFile.substring(0, slash) : "";
        Path base = dir.isEmpty() ? Path.of(".") : Path.of(dir);
        String key = base.resolve(modulePath).normalize().toString().replace('\\', '/');
        for (String ext : EXTENSIONS) {
            if (key.endsWith(ext)) {
                key = key.substring(0, key.length() - ext.length());
                break;
            }
        }
        if (!sourceByModuleKey.containsKey(key)) {
            String withIndex = key + "/index";
            if (sourceByModuleKey.containsKey(withIndex)) {
                return withIndex;
            }
            return null;
        }
        return key;
    }

    /** The module key of a source file: its {@code relFile} without the extension. */
    private static String moduleKey(String relFile) {
        String key = relFile.replace('\\', '/');
        for (String ext : EXTENSIONS) {
            if (key.endsWith(ext)) {
                return key.substring(0, key.length() - ext.length());
            }
        }
        return key;
    }
}
