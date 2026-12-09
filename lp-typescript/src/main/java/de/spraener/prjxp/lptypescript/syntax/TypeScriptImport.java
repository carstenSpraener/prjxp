package de.spraener.prjxp.lptypescript.syntax;

import java.util.Map;

/**
 * One parsed {@code import} statement of a TypeScript file.
 * <p>
 * Imports are parsed for type resolution only — they never produce an {@code IMPORT} edge
 * (decision Q4 of the phase overview).
 *
 * @param relFile                  the project-relative path of the importing file;
 *                                 {@code null} when the import was parsed by the shared
 *                                 scanner, which does not know the project-relative path
 *                                 (the graph builder re-attaches it)
 * @param modulePath               the module path as written ({@code './calculator'},
 *                                 {@code '@angular/core'})
 * @param defaultLocal             the local name of a default import, or {@code null}
 * @param namespaceLocal           the local name of a namespace import ({@code * as X}),
 *                                 or {@code null}
 * @param namedLocalToImported     local name to imported name for named imports
 *                                 ({@code B as C} maps {@code C} to {@code B}); empty when
 *                                 there are no named imports
 * @param typeOnly                 {@code true} for {@code import type { ... }}
 */
public record TypeScriptImport(
        String relFile,
        String modulePath,
        String defaultLocal,
        String namespaceLocal,
        Map<String, String> namedLocalToImported,
        boolean typeOnly) {
}
