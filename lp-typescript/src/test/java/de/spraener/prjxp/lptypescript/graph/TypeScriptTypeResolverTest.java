package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptImport;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptTypeResolver}: the resolution order (exact id, import, same
 * file, project-wide unique simple name), ambiguity, and the cycle-safe
 * {@code superTypeIds}.
 */
public class TypeScriptTypeResolverTest {

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static TypeScriptSourceFile source(String relFile, String content) {
        List<String> lines = List.of(content.split("\n", -1));
        int slash = relFile.lastIndexOf('/');
        String baseName = slash >= 0 ? relFile.substring(slash + 1) : relFile;
        String moduleName = baseName.endsWith(".ts") ? baseName.substring(0, baseName.length() - 3) : baseName;
        TypeScriptFileModel model = new TypeScriptStructureScanner().scan(moduleName, baseName, lines);
        return new TypeScriptSourceFile(model, relFile);
    }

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

    private static TypeScriptTypeResolver resolver(TypeScriptSourceFile... sources) {
        List<TypeScriptSourceFile> list = List.of(sources);
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(list);
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(list, allImports(sources));
        return new TypeScriptTypeResolver(index, importIndex);
    }

    // ------------------------------------------------------------------
    // Resolution order
    // ------------------------------------------------------------------

    @Test
    public void exactTypeId_resolvesDirectly() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A {\n  x: number;\n}\n"),
                source("b.ts", "class T {\n  y: number;\n}\n"));

        assertThat(uut.resolve("b.T", "a.ts")).contains("b.T");
    }

    @Test
    public void importWinsOverSameFile() {
        // a.ts imports T from b.ts AND declares its own T (invalid TS, but the stage
        // order must be observable): the import (stage 2) wins over the same file (stage 3)
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "import { T } from './b';\nclass T {\n  x: number;\n}\n"),
                source("b.ts", "export class T {\n  y: number;\n}\n"));

        assertThat(uut.resolve("T", "a.ts")).contains("b.T");
    }

    @Test
    public void sameFileWinsOverProjectWideAmbiguity() {
        // no import; a.ts declares T itself, c.ts declares another T:
        // stage 3 (same file) resolves before stage 4 would see the ambiguity
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class T {\n  x: number;\n}\n"),
                source("c.ts", "class T {\n  y: number;\n}\n"));

        assertThat(uut.resolve("T", "a.ts")).contains("a.T");
    }

    @Test
    public void projectWideUniqueSimpleName_resolves() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A {\n  t: T;\n}\n"),
                source("b.ts", "class T {\n  y: number;\n}\n"));

        assertThat(uut.resolve("T", "a.ts")).contains("b.T");
    }

    @Test
    public void twoSameNamedTypesWithoutImport_areAmbiguous() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A {\n  t: T;\n}\n"),
                source("b.ts", "class T {\n  y: number;\n}\n"),
                source("c.ts", "class T {\n  z: number;\n}\n"));

        assertThat(uut.resolve("T", "a.ts")).isEmpty();
    }

    @Test
    public void importResolvesAmbiguity() {
        // two in-project Ts, but a.ts imports the one from b.ts: stage 2 yields exactly one
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "import { T } from './b';\nclass A {\n  t: T;\n}\n"),
                source("b.ts", "export class T {\n  y: number;\n}\n"),
                source("c.ts", "class T {\n  z: number;\n}\n"));

        assertThat(uut.resolve("T", "a.ts")).contains("b.T");
    }

    @Test
    public void qualifiedNameWithNamespaceImport_resolves() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "import * as NS from './b';\nclass A {\n  t: NS.T;\n}\n"),
                source("b.ts", "export class T {\n  y: number;\n}\n"));

        assertThat(uut.resolve("NS.T", "a.ts")).contains("b.T");
    }

    @Test
    public void unresolvableNames_yieldEmpty() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A {\n  x: HTMLElement;\n  y: string;\n  z: number;\n}\n"));

        assertThat(uut.resolve("HTMLElement", "a.ts")).isEmpty();
        assertThat(uut.resolve("string", "a.ts")).isEmpty();
        assertThat(uut.resolve("number", "a.ts")).isEmpty();
        assertThat(uut.resolve(null, "a.ts")).isEmpty();
        assertThat(uut.resolve("  ", "a.ts")).isEmpty();
    }

    @Test
    public void unionCannotResolveToASingleType() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A {\n  x: A | B;\n}\n"),
                source("b.ts", "class A {\n  y: number;\n}\nclass B {\n  z: number;\n}\n"));

        assertThat(uut.resolve("A | B", "a.ts")).isEmpty();
    }

    // ------------------------------------------------------------------
    // superTypeIds
    // ------------------------------------------------------------------

    @Test
    public void superTypeIds_followsTheExtendsChain() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A extends B {\n}\nclass B extends C {\n}\nclass C {\n}\n"));

        assertThat(uut.superTypeIds("a.A")).containsExactly("a.B", "a.C");
    }

    @Test
    public void superTypeIds_isCycleSafe() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A extends B {\n}\nclass B extends A {\n}\n"));

        assertThat(uut.superTypeIds("a.A")).containsExactly("a.B");
    }

    @Test
    public void superTypeIds_stopsAtUnresolvableLinks() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A extends HTMLElement {\n}\n"));

        assertThat(uut.superTypeIds("a.A")).isEmpty();
    }

    @Test
    public void superTypeIds_unknownTypeYieldsEmpty() {
        TypeScriptTypeResolver uut = resolver(
                source("a.ts", "class A {\n}\n"));

        assertThat(uut.superTypeIds("a.Missing")).isEmpty();
        assertThat(uut.superTypeIds(null)).isEmpty();
    }
}
