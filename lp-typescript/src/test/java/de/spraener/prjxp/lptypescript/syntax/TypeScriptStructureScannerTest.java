package de.spraener.prjxp.lptypescript.syntax;

import de.spraener.prjxp.common.util.ChunkRange;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Unit tests for the shared {@link TypeScriptStructureScanner}, driven by the same
 * snapshot fixtures the chunker snapshot test uses.
 */
public class TypeScriptStructureScannerTest {

    private final TypeScriptStructureScanner uut = new TypeScriptStructureScanner();

    private TypeScriptFileModel scanFixture(String fixtureName) throws Exception {
        File file = new File(getClass().getResource("/ts/snapshot/" + fixtureName).getFile());
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        return uut.scan(TypeScriptMemberIds.moduleName(file), file.getName(), lines);
    }

    @Test
    public void multiclassProducesTwoTypesIncludingNestedClass() throws Exception {
        TypeScriptFileModel model = scanFixture("multiclass.ts");

        assertThat(model.moduleName()).isEqualTo("multiclass");
        assertThat(model.fileBaseName()).isEqualTo("multiclass.ts");
        assertThat(model.types()).hasSize(2);

        TypeScriptType outer = model.types().get(0);
        assertThat(outer.name()).isEqualTo("OuterService");
        assertThat(outer.id()).isEqualTo("multiclass.OuterService");
        assertThat(outer.startLine()).isEqualTo(5);
        assertThat(outer.endLine()).isEqualTo(21);
        assertThat(outer.members()).hasSize(2);
        assertThat(outer.members().get(0).name()).isEqualTo("doOuter");
        assertThat(outer.members().get(0).id()).isEqualTo("multiclass.OuterService.doOuter");
        assertThat(outer.members().get(0).startLine()).isEqualTo(11);
        assertThat(outer.members().get(0).endLine()).isEqualTo(14);
        assertThat(outer.members().get(0).docStartLine()).isEqualTo(8);
        // The nested class' method is visible from the outer class as well (existing behavior)
        assertThat(outer.members().get(1).name()).isEqualTo("doInner");
        assertThat(outer.members().get(1).id()).isEqualTo("multiclass.OuterService.doInner");
        assertThat(outer.members().get(1).startLine()).isEqualTo(16);
        assertThat(outer.members().get(1).endLine()).isEqualTo(19);
        assertThat(outer.members().get(1).docStartLine()).isEqualTo(-1);

        TypeScriptType inner = model.types().get(1);
        assertThat(inner.name()).isEqualTo("Inner");
        assertThat(inner.id()).isEqualTo("multiclass.Inner");
        assertThat(inner.startLine()).isEqualTo(15);
        assertThat(inner.endLine()).isEqualTo(20);
        assertThat(inner.members()).hasSize(1);
        assertThat(inner.members().get(0).id()).isEqualTo("multiclass.Inner.doInner");
        assertThat(inner.members().get(0).startLine()).isEqualTo(16);
        assertThat(inner.members().get(0).endLine()).isEqualTo(19);
        assertThat(inner.members().get(0).docStartLine()).isEqualTo(-1);

        assertThat(model.functions()).isEmpty();
        assertThat(model.hasImports()).isTrue();
        assertThat(model.importsFromLine()).isEqualTo(0);
        assertThat(model.importsToLine()).isEqualTo(1);
        assertThat(model.importRange().toCode()).isEqualTo("import { Injectable } from '@angular/core';\n");
    }

    @Test
    public void functionsIncludesNestedFunction() throws Exception {
        TypeScriptFileModel model = scanFixture("functions.ts");

        assertThat(model.types()).isEmpty();
        assertThat(model.functions()).hasSize(3);

        TypeScriptFunction add = model.functions().get(0);
        assertThat(add.name()).isEqualTo("add");
        assertThat(add.id()).isEqualTo("functions.add");
        assertThat(add.startLine()).isEqualTo(3);
        assertThat(add.endLine()).isEqualTo(7);
        assertThat(add.docStartLine()).isEqualTo(0);

        TypeScriptFunction wrap = model.functions().get(1);
        assertThat(wrap.name()).isEqualTo("wrap");
        assertThat(wrap.id()).isEqualTo("functions.wrap");
        assertThat(wrap.startLine()).isEqualTo(8);
        assertThat(wrap.endLine()).isEqualTo(16);
        assertThat(wrap.docStartLine()).isEqualTo(-1);

        // The function nested inside wrap is part of the model as well (existing behavior)
        TypeScriptFunction inner = model.functions().get(2);
        assertThat(inner.name()).isEqualTo("inner");
        assertThat(inner.id()).isEqualTo("functions.inner");
        assertThat(inner.startLine()).isEqualTo(10);
        assertThat(inner.endLine()).isEqualTo(14);
        assertThat(inner.docStartLine()).isEqualTo(-1);

        assertThat(model.hasImports()).isFalse();
        assertThat(model.importsFromLine()).isEqualTo(-1);
        assertThat(model.importsToLine()).isEqualTo(0);
        assertThat(model.importRange()).isSameAs(ChunkRange.EMPTY);
        assertThat(model.importRange().toCode()).isEmpty();
    }

    @Test
    public void controlFlowIsNotAMemberButConstructorIs() throws Exception {
        TypeScriptFileModel model = scanFixture("oddities.ts");

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("OddService");
        assertThat(type.id()).isEqualTo("oddities.OddService");
        assertThat(type.startLine()).isEqualTo(3);
        assertThat(type.endLine()).isEqualTo(14);

        // The `if (...) {` block inside process() is control flow, not a member;
        // the commented-out `class Ghost` is not a type.
        assertThat(type.members()).hasSize(2);
        assertThat(type.members().get(0).name()).isEqualTo("constructor");
        assertThat(type.members().get(0).id()).isEqualTo("oddities.OddService.constructor");
        assertThat(type.members().get(0).startLine()).isEqualTo(4);
        assertThat(type.members().get(0).endLine()).isEqualTo(7);
        assertThat(type.members().get(1).name()).isEqualTo("process");
        assertThat(type.members().get(1).id()).isEqualTo("oddities.OddService.process");
        assertThat(type.members().get(1).startLine()).isEqualTo(8);
        assertThat(type.members().get(1).endLine()).isEqualTo(13);
        assertThat(type.members()).noneMatch(m -> m.name().equals("if"));

        assertThat(model.functions()).isEmpty();
        assertThat(model.hasImports()).isFalse();
    }

    @Test
    public void emptyFileHasOnlyImports() throws Exception {
        TypeScriptFileModel model = scanFixture("empty.ts");

        assertThat(model.types()).isEmpty();
        assertThat(model.functions()).isEmpty();
        assertThat(model.hasImports()).isTrue();
        assertThat(model.importsFromLine()).isEqualTo(0);
        assertThat(model.importsToLine()).isEqualTo(2);
        assertThat(model.importRange().toCode())
                .isEqualTo("import { Component } from '@angular/core';\n"
                         + "import { Title } from '@angular/platform-browser';\n");
    }

    @Test
    public void moduleNameDropsOnlyTheTsSuffix() {
        assertThat(TypeScriptMemberIds.moduleName(new File("foo.ts"))).isEqualTo("foo");
        assertThat(TypeScriptMemberIds.moduleName(new File("foo.d.ts"))).isEqualTo("foo.d");
        assertThat(TypeScriptMemberIds.moduleName(new File("foo"))).isEqualTo("foo");
    }

    @Test
    public void idHelpersComposeDottedIds() {
        assertThat(TypeScriptMemberIds.typeId("mod", "Type")).isEqualTo("mod.Type");
        assertThat(TypeScriptMemberIds.memberId("mod.Type", "member")).isEqualTo("mod.Type.member");
        assertThat(TypeScriptMemberIds.functionId("mod", "fn")).isEqualTo("mod.fn");
        assertThat(TypeScriptMemberIds.importsId("mod")).isEqualTo("mod.imports");
        assertThat(TypeScriptMemberIds.docId("mod.Type.member")).isEqualTo("mod.Type.member.jsdoc");
    }

    // ------------------------------------------------------------------
    // Phase 03: header, fields, params, return types, interface signatures,
    // enums, type aliases, imports
    // ------------------------------------------------------------------

    private TypeScriptFileModel scan(String moduleName, String content) {
        return uut.scan(moduleName, moduleName + ".ts", List.of(content.split("\n", -1)));
    }

    @Test
    public void classHeader_parsesExtendsImplementsAndGenerics() {
        TypeScriptFileModel model = scan("m", """
                export class Foo<T, U> extends Base<T> implements A, B {
                }
                """);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("Foo");          // generics cut off
        assertThat(type.id()).isEqualTo("m.Foo");
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.CLASS);
        assertThat(type.extendsTypes()).containsExactly("Base<T>");
        assertThat(type.implementsTypes()).containsExactly("A", "B");
    }

    @Test
    public void interfaceHeader_parsesMultipleExtends_noImplements() {
        TypeScriptFileModel model = scan("m", """
                export interface I extends A, B {
                }
                """);

        TypeScriptType type = model.types().get(0);
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.INTERFACE);
        assertThat(type.extendsTypes()).containsExactly("A", "B");
        assertThat(type.implementsTypes()).isEmpty();
    }

    @Test
    public void fields_areParsedWithTheirTypeAnnotation() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  private radius: number;
                  public readonly center: Point;
                  plain: string;
                  noAnnotation = 5;
                  generic: Promise<Foo[]>;
                }
                """);

        TypeScriptType type = model.types().get(0);
        assertThat(type.fields()).extracting(TypeScriptField::name, TypeScriptField::typeName)
                .containsExactly(
                        tuple("radius", "number"),
                        tuple("center", "Point"),
                        tuple("plain", "string"),
                        tuple("generic", "Promise<Foo[]>"));
    }

    @Test
    public void fieldsInsideMemberBodies_areNotFields() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  x: number;
                  m() {
                    local: string;
                    const y = 1;
                  }
                }
                """);

        assertThat(model.types().get(0).fields()).extracting(TypeScriptField::name)
                .containsExactly("x");
    }

    @Test
    public void params_areParsedWithModifiersOptionalityAndRest() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  scale(factor: number, other: Circle, opt?: string, ...rest: number[]) {
                  }
                }
                """);

        TypeScriptMember member = model.types().get(0).members().get(0);
        assertThat(member.params()).hasSize(4);
        assertThat(member.params().get(0)).isEqualTo(new TypeScriptParam("factor", "number", false, false));
        assertThat(member.params().get(1)).isEqualTo(new TypeScriptParam("other", "Circle", false, false));
        assertThat(member.params().get(2)).isEqualTo(new TypeScriptParam("opt", "string", true, false));
        assertThat(member.params().get(3)).isEqualTo(new TypeScriptParam("rest", "number[]", false, true));
    }

    @Test
    public void paramWithoutAnnotation_hasNullType() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  m(a, b: number) {
                  }
                }
                """);

        assertThat(model.types().get(0).members().get(0).params())
                .extracting(TypeScriptParam::name, TypeScriptParam::typeName)
                .containsExactly(
                        tuple("a", null),
                        tuple("b", "number"));
    }

    @Test
    public void constructorParamModifiers_areStripped() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  constructor(private config: string) {
                  }
                }
                """);

        TypeScriptMember member = model.types().get(0).members().get(0);
        assertThat(member.name()).isEqualTo("constructor");
        assertThat(member.kind()).isEqualTo(TypeScriptMemberKind.CONSTRUCTOR);
        assertThat(member.params()).containsExactly(
                new TypeScriptParam("config", "string", false, false, true));
    }

    @Test
    public void returnTypes_areParsed() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  a(): void {
                  }
                  b(): Promise<Foo> {
                  }
                  c() {
                  }
                }
                """);

        assertThat(model.types().get(0).members())
                .extracting(TypeScriptMember::returnTypeName)
                .containsExactly("void", "Promise<Foo>", null);
    }

    @Test
    public void staticMethod_isNotDetected_phase06Boundary() {
        TypeScriptFileModel model = scan("m", """
                export class C {
                  static make(): C {
                  }
                  makeStatic(): C {
                  }
                }
                """);

        // Phase 03 keeps the Phase-01 METHOD_PATTERN unchanged (no `static` modifier):
        // only the non-static method is a member; static detection is a Phase 06 gap.
        assertThat(model.types().get(0).members())
                .extracting(TypeScriptMember::name, TypeScriptMember::isStatic)
                .containsExactly(tuple("makeStatic", false));
    }

    @Test
    public void interfaceSignatures_becomeMembersWithoutBodies() {
        TypeScriptFileModel model = scan("m", """
                export interface I {
                  label: string;
                  area(): number;
                  move(x: number, y: number): void;
                }
                """);

        TypeScriptType type = model.types().get(0);
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.INTERFACE);
        // property signatures are fields, method signatures are members
        assertThat(type.fields()).extracting(TypeScriptField::name).containsExactly("label");
        assertThat(type.members()).hasSize(2);
        assertThat(type.members().get(0).name()).isEqualTo("area");
        assertThat(type.members().get(0).kind()).isEqualTo(TypeScriptMemberKind.INTERFACE_SIGNATURE);
        assertThat(type.members().get(0).startLine()).isEqualTo(2);
        assertThat(type.members().get(0).endLine()).isEqualTo(3);
        assertThat(type.members().get(0).returnTypeName()).isEqualTo("number");
        assertThat(type.members().get(1).name()).isEqualTo("move");
        assertThat(type.members().get(1).params()).extracting(TypeScriptParam::name)
                .containsExactly("x", "y");
    }

    @Test
    public void enum_becomesATypeWithoutMembers() {
        TypeScriptFileModel model = scan("m", """
                export enum Color {
                  RED,
                  GREEN
                }
                """);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("Color");
        assertThat(type.id()).isEqualTo("m.Color");
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.ENUM);
        assertThat(type.members()).isEmpty();
        assertThat(type.fields()).isEmpty();
        assertThat(type.extendsTypes()).isEmpty();
    }

    @Test
    public void typeAlias_becomesATypeWithoutMembers() {
        TypeScriptFileModel model = scan("m", """
                export type Name = string;
                export type Pair<T> = [T, T];
                """);

        assertThat(model.types()).hasSize(2);
        assertThat(model.types().get(0).name()).isEqualTo("Name");
        assertThat(model.types().get(0).kind()).isEqualTo(TypeScriptTypeKind.TYPE_ALIAS);
        assertThat(model.types().get(1).name()).isEqualTo("Pair");
        assertThat(model.types().get(1).kind()).isEqualTo(TypeScriptTypeKind.TYPE_ALIAS);
        assertThat(model.types().get(0).members()).isEmpty();
    }

    @Test
    public void declareDeclarations_areNotDetected() {
        TypeScriptFileModel model = scan("m", """
                export declare class Ghost {
                }
                """);

        assertThat(model.types()).isEmpty();
    }

    @Test
    public void imports_areParsedIntoTheModel() {
        TypeScriptFileModel model = scan("m", """
                import { A, B as C } from './x';
                import type { T } from './y';
                import D from './z';
                import * as NS from './w';
                import './side';
                """);

        assertThat(model.imports()).hasSize(5);
        assertThat(model.imports().get(0).modulePath()).isEqualTo("./x");
        assertThat(model.imports().get(0).namedLocalToImported()).containsEntry("C", "B");
        assertThat(model.imports().get(1).typeOnly()).isTrue();
        assertThat(model.imports().get(2).defaultLocal()).isEqualTo("D");
        assertThat(model.imports().get(3).namespaceLocal()).isEqualTo("NS");
        assertThat(model.imports().get(4).modulePath()).isEqualTo("./side");
        assertThat(model.imports().get(4).namedLocalToImported()).isEmpty();
        // the scanner does not know the project-relative path
        assertThat(model.imports()).allSatisfy(imp -> assertThat(imp.relFile()).isNull());
    }

    @Test
    public void helperMethodsClassifyLines() {
        assertThat(uut.isMethodLine("    doThing(): void {")).isTrue();
        assertThat(uut.isMethodLine("    if (x) {")).isTrue();
        assertThat(uut.isMethodLine("    private value = 1;")).isFalse();

        assertThat(uut.isControlFlowKeyword("if")).isTrue();
        assertThat(uut.isControlFlowKeyword("doThing")).isFalse();

        assertThat(uut.extractMethodName("    doThing(): void {")).isEqualTo("doThing");
        assertThat(uut.extractMethodName("    not a method")).isEqualTo("unknown");
        assertThat(uut.extractFunctionName("export function fn(a: number)")).isEqualTo("fn");
        assertThat(uut.extractFunctionName("    not a function")).isEqualTo("unknown");

        List<String> lines = List.of("class C {", "    m() {", "    }", "}");
        assertThat(uut.findClassEndLine(lines, 0)).isEqualTo(4);
        assertThat(uut.findMethodEndLine(lines, 1)).isEqualTo(3);
        assertThat(uut.findJsDocStart(List.of("/**", " * doc", " */", "code"), 2)).isEqualTo(0);
    }
}
