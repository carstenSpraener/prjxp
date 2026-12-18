package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFunction;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptImport;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptMemberScope}: parameters, annotated locals, {@code new} locals,
 * assignments to known names, own and inherited fields, namespace imports.
 */
public class TypeScriptMemberScopeTest {

    /** Scans inline content as the file at {@code relFile} (no fixture file needed). */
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

    /** The scope of the member named {@code memberName} in the given sources. */
    private static TypeScriptMemberScope scopeOf(String memberName, TypeScriptSourceFile... sources) {
        List<TypeScriptSourceFile> list = List.of(sources);
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(list);
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(list, allImports(sources));
        TypeScriptTypeResolver types = new TypeScriptTypeResolver(index, importIndex);
        for (TypeScriptMemberEntry entry : index.members()) {
            if (entry.member().name().equals(memberName)) {
                TypeScriptSourceFile src = list.stream()
                        .filter(s -> s.relFile().equals(entry.relFile()))
                        .findFirst().orElseThrow();
                List<String> body = bodyLines(src, entry.member().startLine(), entry.member().endLine());
                return TypeScriptMemberScope.of(entry.typeId(), entry.relFile(),
                        entry.member().params(), body, index, types, importIndex);
            }
        }
        throw new AssertionError("member " + memberName + " not found");
    }

    /** The scope of the top-level function named {@code functionName} in the given sources. */
    private static TypeScriptMemberScope functionScopeOf(String functionName,
                                                         TypeScriptSourceFile... sources) {
        List<TypeScriptSourceFile> list = List.of(sources);
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(list);
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(list, allImports(sources));
        TypeScriptTypeResolver types = new TypeScriptTypeResolver(index, importIndex);
        for (TypeScriptFunctionEntry entry : index.functions()) {
            if (entry.function().name().equals(functionName)) {
                TypeScriptSourceFile src = list.stream()
                        .filter(s -> s.relFile().equals(entry.relFile()))
                        .findFirst().orElseThrow();
                TypeScriptFunction function = entry.function();
                List<String> body = bodyLines(src, function.startLine(), function.endLine());
                return TypeScriptMemberScope.of(null, entry.relFile(),
                        List.of(), body, index, types, importIndex);
            }
        }
        throw new AssertionError("function " + functionName + " not found");
    }

    /** The raw body lines {@code [startLine + 1, endLine)} of the declaration. */
    private static List<String> bodyLines(TypeScriptSourceFile src, int startLine, int endLine) {
        List<String> body = new ArrayList<>();
        for (int i = startLine + 1; i < endLine && i < src.model().lines().size(); i++) {
            body.add(src.model().lines().get(i));
        }
        return body;
    }

    // ------------------------------------------------------------------
    // Parameters
    // ------------------------------------------------------------------

    @Test
    public void parameterType_isInScope() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(a: number, b: string): void {
                  }
                }
                """);

        TypeScriptMemberScope scope = scopeOf("run", f);

        assertThat(scope.typeOf("a")).isEqualTo("number");
        assertThat(scope.typeOf("b")).isEqualTo("string");
    }

    @Test
    public void untypedParameter_notInScope() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(obj): void {
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("obj")).isNull();
    }

    // ------------------------------------------------------------------
    // Locals
    // ------------------------------------------------------------------

    @Test
    public void annotatedLocal_isInScope() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(): void {
                    const x: Foo = make();
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("x")).isEqualTo("Foo");
    }

    @Test
    public void newLocal_isInScope() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(): void {
                    const x = new Foo();
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("x")).isEqualTo("Foo");
    }

    @Test
    public void assignmentToKnownField_updatesType() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  x: A;
                  run(): void {
                    x = new B();
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("x")).isEqualTo("B");
    }

    @Test
    public void assignmentToUnknownName_isIgnored() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(): void {
                    y = new B();
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("y")).isNull();
    }

    @Test
    public void laterDeclaration_overridesEarlier() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(): void {
                    let x: A;
                    let x = new B();
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("x")).isEqualTo("B");
    }

    // ------------------------------------------------------------------
    // Fields
    // ------------------------------------------------------------------

    @Test
    public void ownField_isInScope() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  calc: Calculator;
                  run(): void {
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("calc")).isEqualTo("Calculator");
    }

    @Test
    public void inheritedField_isInScope() {
        TypeScriptSourceFile base = source("base.ts", """
                export class Base {
                  x: A;
                }
                """);
        TypeScriptSourceFile derived = source("derived.ts", """
                import { Base } from './base';
                export class Derived extends Base {
                  run(): void {
                  }
                }
                """);

        assertThat(scopeOf("run", base, derived).typeOf("x")).isEqualTo("A");
    }

    @Test
    public void ownField_winsOverInherited() {
        TypeScriptSourceFile base = source("base.ts", """
                export class Base {
                  x: A;
                }
                """);
        TypeScriptSourceFile derived = source("derived.ts", """
                import { Base } from './base';
                export class Derived extends Base {
                  x: B;
                  run(): void {
                  }
                }
                """);

        assertThat(scopeOf("run", base, derived).typeOf("x")).isEqualTo("B");
    }

    // ------------------------------------------------------------------
    // Unknown names, enclosing type, namespaces
    // ------------------------------------------------------------------

    @Test
    public void unknownName_returnsNull() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(): void {
                  }
                }
                """);

        assertThat(scopeOf("run", f).typeOf("nope")).isNull();
        assertThat(scopeOf("run", f).typeOf(null)).isNull();
    }

    @Test
    public void topLevelFunction_nullEnclosingTypeId() {
        // the Phase-01 function pattern requires the declaration line to end in ")"
        TypeScriptSourceFile f = source("f.ts", """
                export function helper()
                {
                }
                """);

        assertThat(functionScopeOf("helper", f).enclosingTypeId()).isNull();
    }

    @Test
    public void member_enclosingTypeIdIsTheDeclaringType() {
        TypeScriptSourceFile f = source("f.ts", """
                export class F {
                  run(): void {
                  }
                }
                """);

        assertThat(scopeOf("run", f).enclosingTypeId()).isEqualTo("f.F");
    }

    @Test
    public void isNamespace_trueForNamespaceImport() {
        TypeScriptSourceFile mod = source("mod.ts", """
                export class M {
                  foo(): void {
                  }
                }
                """);
        TypeScriptSourceFile user = source("user.ts", """
                import * as NS from './mod';
                export class U {
                  run(): void {
                  }
                }
                """);

        TypeScriptMemberScope scope = scopeOf("run", mod, user);

        assertThat(scope.isNamespace("NS")).isTrue();
        assertThat(scope.isNamespace("X")).isFalse();
        assertThat(scope.isNamespace(null)).isFalse();
    }
}
