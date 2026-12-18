package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptField;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptParam;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The per-member type environment of a TypeScript member or top-level function: the
 * enclosing type id (or {@code null} for a free function) plus a map of variable name to
 * raw type text.
 *
 * <p>Variables are collected in precedence order (later wins for the same name):
 * <ol>
 *   <li>fields of the enclosing type (win) and its resolvable supertypes;</li>
 *   <li>parameters;</li>
 *   <li>locals from the masked body, in pattern order (later pattern wins):
 *       {@code const/let/var x: T}, {@code const/let/var x = new T()}, and
 *       {@code x = new T()} (the last only for an already known name).</li>
 * </ol>
 *
 * <p>Names are case-sensitive — TypeScript names are case-sensitive.
 */
public final class TypeScriptMemberScope {

    /** {@code const/let/var x: T} — the type text runs to {@code =}, {@code ;} or end of line. */
    private static final Pattern LOCAL_ANNOTATED =
            Pattern.compile("(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*:\\s*([^=;\\n]+)");

    /** {@code const/let/var x = new T()} */
    private static final Pattern LOCAL_NEW =
            Pattern.compile("(?:const|let|var)\\s+([A-Za-z_$][\\w$]*)\\s*=\\s*new\\s+([A-Za-z_$][\\w$.]*)");

    /** {@code x = new T()} — an assignment to an already known local. */
    private static final Pattern ASSIGN_NEW =
            Pattern.compile("([A-Za-z_$][\\w$]*)\\s*=\\s*new\\s+([A-Za-z_$][\\w$.]*)");

    private final String enclosingTypeId;
    private final String relFile;
    private final Map<String, String> variableTypes;
    private final TypeScriptImportIndex imports;

    private TypeScriptMemberScope(String enclosingTypeId, String relFile,
                                  Map<String, String> variableTypes, TypeScriptImportIndex imports) {
        this.enclosingTypeId = enclosingTypeId;
        this.relFile = relFile;
        this.variableTypes = variableTypes;
        this.imports = imports;
    }

    /**
     * Builds the scope of the given member or function.
     *
     * @param enclosingTypeId the id of the enclosing type; {@code null} for a top-level function
     * @param relFile         the project-relative path of the file (for namespace-import detection)
     * @param params          the member's parameters (empty for a function)
     * @param maskedBodyLines the member's masked body lines ({@code startLine + 1 .. endLine})
     * @param index           the symbol index (for the fields of the type chain)
     * @param types           the type resolver (for the supertype chain)
     * @param imports         the import index (for namespace-import detection)
     */
    public static TypeScriptMemberScope of(String enclosingTypeId, String relFile,
                                           List<TypeScriptParam> params,
                                           List<String> maskedBodyLines,
                                           TypeScriptSymbolIndex index,
                                           TypeScriptTypeResolver types,
                                           TypeScriptImportIndex imports) {
        Map<String, String> variableTypes = new LinkedHashMap<>();
        if (enclosingTypeId != null) {
            // Own type's fields win over supertype fields (most derived first)
            index.typeById(enclosingTypeId)
                    .ifPresent(entry -> addFields(variableTypes, entry.type(), false));
            for (String superId : types.superTypeIds(enclosingTypeId)) {
                index.typeById(superId)
                        .ifPresent(entry -> addFields(variableTypes, entry.type(), true));
            }
        }
        for (TypeScriptParam param : params) {
            if (param.typeName() != null) {
                variableTypes.put(param.name(), param.typeName());
            }
        }
        for (String line : maskedBodyLines) {
            addLocals(line, variableTypes);
        }
        return new TypeScriptMemberScope(enclosingTypeId, relFile, variableTypes, imports);
    }

    /** The id of the enclosing type; {@code null} for a top-level function. */
    public String enclosingTypeId() {
        return enclosingTypeId;
    }

    /**
     * The raw type text of the given variable name (parameter, local, or field of the own
     * type chain), or {@code null} when the name is not a known variable.
     */
    public String typeOf(String name) {
        if (name == null) {
            return null;
        }
        return variableTypes.get(name);
    }

    /** {@code true} when {@code name} is a namespace import ({@code * as NS}) of the file. */
    public boolean isNamespace(String name) {
        return name != null && imports.isNamespaceImport(relFile, name);
    }

    /** Adds the type's fields; {@code putIfAbsent} for supertype fields (the own type wins). */
    private static void addFields(Map<String, String> variableTypes, TypeScriptType type,
                                  boolean putIfAbsent) {
        for (TypeScriptField field : type.fields()) {
            if (field.typeName() == null) {
                continue;
            }
            if (putIfAbsent) {
                variableTypes.putIfAbsent(field.name(), field.typeName());
            } else {
                variableTypes.put(field.name(), field.typeName());
            }
        }
    }

    /** Adds the line's locals in pattern order (later pattern wins for the same name). */
    private static void addLocals(String line, Map<String, String> variableTypes) {
        Matcher annotated = LOCAL_ANNOTATED.matcher(line);
        while (annotated.find()) {
            variableTypes.put(annotated.group(1), annotated.group(2).trim());
        }
        Matcher localNew = LOCAL_NEW.matcher(line);
        while (localNew.find()) {
            variableTypes.put(localNew.group(1), localNew.group(2));
        }
        Matcher assignNew = ASSIGN_NEW.matcher(line);
        while (assignNew.find()) {
            // Only an assignment to an already known name (field, parameter or local)
            if (variableTypes.containsKey(assignNew.group(1))) {
                variableTypes.put(assignNew.group(1), assignNew.group(2));
            }
        }
    }
}
