package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptImport;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptImportIndex}: module path resolution (relative paths,
 * extensions, index files, external modules) and local-name resolution (named, named
 * alias, default, namespace, ambiguous). The imports are parsed by the shared scanner
 * from the fixture lines, so the import statement parsing is covered as well.
 */
public class TypeScriptImportIndexTest {

    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    /** Scans the content as the file at {@code relFile} and pairs it with its path. */
    private static TypeScriptSourceFile source(String relFile, String content) {
        List<String> lines = List.of(content.split("\n", -1));
        int slash = relFile.lastIndexOf('/');
        String baseName = slash >= 0 ? relFile.substring(slash + 1) : relFile;
        String moduleName = baseName.endsWith(".ts") ? baseName.substring(0, baseName.length() - 3) : baseName;
        TypeScriptFileModel model = new TypeScriptStructureScanner().scan(moduleName, baseName, lines);
        return new TypeScriptSourceFile(model, relFile);
    }

    /** Flattens the models' imports, re-attaching the project-relative file (as the builder does). */
    private static List<TypeScriptImport> allImports(TypeScriptSourceFile... sources) {
        List<TypeScriptImport> all = new ArrayList<>();
        for (TypeScriptSourceFile src : sources) {
            for (TypeScriptImport imp : src.model().imports()) {
                all.add(new TypeScriptImport(src.relFile(), imp.modulePath(), imp.defaultLocal(),
                        imp.namespaceLocal(), imp.namedLocalToImported(), imp.typeOnly()));
            }
        }
        return all;
    }

    private static TypeScriptImportIndex index(TypeScriptSourceFile... sources) {
        return TypeScriptImportIndex.of(List.of(sources), allImports(sources));
    }

    // ------------------------------------------------------------------
    // Import statement parsing (via the scanner)
    // ------------------------------------------------------------------

    @Test
    public void namedImport_isParsed() {
        TypeScriptSourceFile src = source("a.ts", "import { A, B as C } from './x';\n");

        assertThat(src.model().imports()).hasSize(1);
        TypeScriptImport imp = src.model().imports().get(0);
        assertThat(imp.modulePath()).isEqualTo("./x");
        assertThat(imp.namedLocalToImported()).containsExactlyInAnyOrderEntriesOf(
                java.util.Map.of("A", "A", "C", "B"));
        assertThat(imp.defaultLocal()).isNull();
        assertThat(imp.namespaceLocal()).isNull();
        assertThat(imp.typeOnly()).isFalse();
    }

    @Test
    public void typeOnlyImport_isParsed() {
        TypeScriptSourceFile src = source("a.ts", "import type { T } from './x';\n");

        assertThat(src.model().imports()).hasSize(1);
        assertThat(src.model().imports().get(0).typeOnly()).isTrue();
        assertThat(src.model().imports().get(0).namedLocalToImported()).containsEntry("T", "T");
    }

    @Test
    public void defaultAndCombinedImports_areParsed() {
        TypeScriptSourceFile src = source("a.ts", "import D from './x';\nimport D2, { A } from './y';\n");

        assertThat(src.model().imports()).hasSize(2);
        assertThat(src.model().imports().get(0).defaultLocal()).isEqualTo("D");
        assertThat(src.model().imports().get(1).defaultLocal()).isEqualTo("D2");
        assertThat(src.model().imports().get(1).namedLocalToImported()).containsEntry("A", "A");
    }

    @Test
    public void namespaceImport_isParsed() {
        TypeScriptSourceFile src = source("a.ts", "import * as NS from './x';\n");

        assertThat(src.model().imports()).hasSize(1);
        assertThat(src.model().imports().get(0).namespaceLocal()).isEqualTo("NS");
    }

    @Test
    public void sideEffectImport_isParsedWithoutLocals() {
        TypeScriptSourceFile src = source("a.ts", "import './x';\n");

        assertThat(src.model().imports()).hasSize(1);
        TypeScriptImport imp = src.model().imports().get(0);
        assertThat(imp.modulePath()).isEqualTo("./x");
        assertThat(imp.defaultLocal()).isNull();
        assertThat(imp.namespaceLocal()).isNull();
        assertThat(imp.namedLocalToImported()).isEmpty();
    }

    @Test
    public void unsupportedForms_areNotParsed() {
        assertThat(source("a.ts", "export { A } from './x';\n").model().imports()).isEmpty();
        assertThat(source("a.ts", "import x = require('./x');\n").model().imports()).isEmpty();
        assertThat(source("a.ts", "import { A,\n  B } from './x';\n").model().imports()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Module path resolution
    // ------------------------------------------------------------------

    @Test
    public void relativeImport_resolvesToTargetFile() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export class X {\n  a: number;\n}\n"),
                source("src/a.ts", "import { X } from './x';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "X")).contains("x.X");
    }

    @Test
    public void parentRelativeImport_resolvesAcrossDirectories() {
        TypeScriptImportIndex idx = index(
                source("src/models/user.ts", "export class User {\n  id: string;\n}\n"),
                source("src/app/a.ts", "import { User } from '../models/user';\n"));

        assertThat(idx.resolveLocal("src/app/a.ts", "User")).contains("user.User");
    }

    @Test
    public void importWithJsExtension_stripsTheExtension() {
        TypeScriptImportIndex idx = index(
                source("src/foo.ts", "export class Foo {\n  v: number;\n}\n"),
                source("src/a.ts", "import { Foo } from './foo.js';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Foo")).contains("foo.Foo");
    }

    @Test
    public void directoryImport_resolvesToIndexFile() {
        TypeScriptImportIndex idx = index(
                source("src/dir/index.ts", "export class Dir {\n  v: number;\n}\n"),
                source("src/a.ts", "import { Dir } from './dir';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Dir")).contains("index.Dir");
    }

    @Test
    public void externalModule_isNotResolved() {
        TypeScriptImportIndex idx = index(
                source("src/a.ts", "import { Component } from '@angular/core';\n"
                        + "import { readFileSync } from 'node:fs';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Component")).isEmpty();
        assertThat(idx.resolveLocal("src/a.ts", "readFileSync")).isEmpty();
    }

    @Test
    public void relativeImportToMissingFile_isNotResolved() {
        TypeScriptImportIndex idx = index(
                source("src/a.ts", "import { Ghost } from './ghost';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Ghost")).isEmpty();
    }

    // ------------------------------------------------------------------
    // Local name resolution
    // ------------------------------------------------------------------

    @Test
    public void namedAlias_resolvesUnderTheLocalNameOnly() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export class X {\n  a: number;\n}\n"),
                source("src/a.ts", "import { X as Y } from './x';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Y")).contains("x.X");
        assertThat(idx.resolveLocal("src/a.ts", "X")).isEmpty();
    }

    @Test
    public void defaultImport_resolvesWhenTheTypeExists() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export class X {\n  a: number;\n}\n"),
                source("src/a.ts", "import X from './x';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "X")).contains("x.X");
    }

    @Test
    public void defaultImport_fallsBackToTheSingleTypeOfTheTargetFile() {
        TypeScriptImportIndex idx = index(
                source("src/y.ts", "export class Only {\n  v: number;\n}\n"),
                source("src/a.ts", "import Y from './y';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Y")).contains("y.Only");
    }

    @Test
    public void defaultImportWithoutSingleType_isEmpty() {
        TypeScriptImportIndex idx = index(
                source("src/y.ts", "export class One {\n  a: number;\n}\n"
                        + "export class Two {\n  b: number;\n}\n"),
                source("src/a.ts", "import Y from './y';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "Y")).isEmpty();
    }

    @Test
    public void namespaceLocal_isNotATypeName() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export class X {\n  a: number;\n}\n"
                        + "export class Z {\n  b: number;\n}\n"),
                source("src/a.ts", "import * as NS from './x';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "NS")).isEmpty();
        assertThat(idx.typesOfModule("src/a.ts", "NS")).containsExactly("x.X", "x.Z");
        assertThat(idx.typesOfModule("src/a.ts", "OTHER")).isEmpty();
    }

    @Test
    public void ambiguousLocalName_isEmpty() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export class H {\n  a: number;\n}\n"),
                source("src/y.ts", "export class H {\n  b: number;\n}\n"),
                source("src/a.ts", "import { H } from './x';\nimport { H } from './y';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "H")).isEmpty();
    }

    @Test
    public void sameLocalNameResolvingToTheSameType_isNotAmbiguous() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export class H {\n  a: number;\n}\n"),
                source("src/a.ts", "import { H } from './x';\nimport { H as H2 } from './x';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "H")).contains("x.H");
    }

    @Test
    public void importOfAFunction_notAType_isEmpty() {
        TypeScriptImportIndex idx = index(
                source("src/x.ts", "export function f(a: number) {\n  return a;\n}\n"),
                source("src/a.ts", "import { f } from './x';\n"));

        assertThat(idx.resolveLocal("src/a.ts", "f")).isEmpty();
    }
}
