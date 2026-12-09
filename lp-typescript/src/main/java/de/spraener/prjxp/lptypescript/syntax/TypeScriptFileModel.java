package de.spraener.prjxp.lptypescript.syntax;

import de.spraener.prjxp.common.util.ChunkRange;

import java.util.List;

/**
 * The structural model of one TypeScript file, as produced by
 * {@link TypeScriptStructureScanner}. Consumed by the chunker (and, from Phase 02 on, the
 * graph builder).
 *
 * @param fileBaseName    the file name as on disk (e.g. {@code foo.ts})
 * @param moduleName      the module name (base name without ".ts")
 * @param lines           the file's lines, 0-based
 * @param importsFromLine first line matching the import pattern; -1 when the file has no import line
 * @param importsToLine   exclusive end of the import range; 0 when the file has no import line
 * @param types           all type declarations in file order (nested classes included;
 *                         enums and type aliases included from Phase 03 on — the chunker
 *                         skips those kinds)
 * @param functions       all lines matching the function pattern in file order (nested functions included)
 * @param imports         the parsed import statements in line order; the {@code relFile}
 *                        component is {@code null} (the scanner does not know the
 *                        project-relative path — the graph builder re-attaches it)
 */
public record TypeScriptFileModel(
        String fileBaseName,
        String moduleName,
        List<String> lines,
        int importsFromLine,
        int importsToLine,
        List<TypeScriptType> types,
        List<TypeScriptFunction> functions,
        List<TypeScriptImport> imports) {

    /**
     * The Phase-01 shape: a model without the Phase-03 import list.
     *
     * @param fileBaseName    the file name as on disk
     * @param moduleName      the module name (base name without ".ts")
     * @param lines           the file's lines, 0-based
     * @param importsFromLine first import line; -1 when there is none
     * @param importsToLine   exclusive end of the import range; 0 when there is none
     * @param types           the type declarations
     * @param functions       the function declarations
     */
    public TypeScriptFileModel(
            String fileBaseName,
            String moduleName,
            List<String> lines,
            int importsFromLine,
            int importsToLine,
            List<TypeScriptType> types,
            List<TypeScriptFunction> functions) {
        this(fileBaseName, moduleName, lines, importsFromLine, importsToLine, types, functions, List.of());
    }

    /** True when the file has at least one import line. */
    public boolean hasImports() {
        return importsFromLine >= 0;
    }

    /** The import range as {@link ChunkRange}; {@link ChunkRange#EMPTY} when there are no imports. */
    public ChunkRange importRange() {
        return hasImports()
                ? new ChunkRange(importsFromLine, importsToLine, lines)
                : ChunkRange.EMPTY;
    }
}
