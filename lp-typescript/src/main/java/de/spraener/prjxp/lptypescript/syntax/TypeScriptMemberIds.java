package de.spraener.prjxp.lptypescript.syntax;

import java.io.File;

/**
 * Single source of truth for all ID texts of the TypeScript language pack.
 * <p>
 * No overload suffix, no parameter list in any ID: the chunker never produced one, and a
 * suffix would break every existing chunk ID and index entry.
 */
public final class TypeScriptMemberIds {

    private TypeScriptMemberIds() {
    }

    /** File base name without ".ts" (or the full name, when it does not end in ".ts"). */
    public static String moduleName(File f) {
        String name = f.getName();
        if (name.endsWith(".ts")) {
            name = name.substring(0, name.length() - 3);
        }
        return name;
    }

    /** ID of a type (class/interface): {@code module + "." + typeName}. */
    public static String typeId(String moduleName, String typeName) {
        return moduleName + "." + typeName;
    }

    /** ID of a type member: {@code typeId + "." + memberName}. */
    public static String memberId(String typeId, String memberName) {
        return typeId + "." + memberName;
    }

    /** ID of a top-level function: {@code module + "." + functionName}. */
    public static String functionId(String moduleName, String functionName) {
        return moduleName + "." + functionName;
    }

    /** ID of the file's import chunk: {@code module + ".imports"}. */
    public static String importsId(String moduleName) {
        return moduleName + ".imports";
    }

    /** ID of the JSDoc chunk belonging to the given owner: {@code ownerId + ".jsdoc"}. */
    public static String docId(String ownerId) {
        return ownerId + ".jsdoc";
    }
}
