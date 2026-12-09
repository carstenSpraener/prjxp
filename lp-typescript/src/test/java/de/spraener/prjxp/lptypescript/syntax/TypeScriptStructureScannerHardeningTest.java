package de.spraener.prjxp.lptypescript.syntax;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Phase 06 hardening tests for {@link TypeScriptStructureScanner}:
 * {@code export default}, BOM, multi-line headers, field syntax, constructor param-properties,
 * rest/destructured params, and robustness (empty, comment-only, unbalanced, cyclic).
 */
public class TypeScriptStructureScannerHardeningTest {

    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static List<String> lines(String... parts) {
        return List.of(parts);
    }

    private static List<String> readFixture(String relPath) {
        try {
            Path path = Path.of("src", "test", "resources", relPath);
            return Files.readAllLines(path, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new AssertionError("Cannot read fixture " + relPath, e);
        }
    }

    // ------------------------------------------------------------------
    // §3.1: export default
    // ------------------------------------------------------------------

    @Test
    public void exportDefaultClass_detected() {
        List<String> ls = lines(
                "export default class Foo {",
                "    bar(): void {",
                "        console.log('x');",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("Foo");
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.CLASS);
        assertThat(type.id()).isEqualTo("mod.Foo");
        assertThat(type.members()).hasSize(1);
        assertThat(type.members().get(0).name()).isEqualTo("bar");
    }

    @Test
    public void exportDefaultInterface_detected() {
        List<String> ls = lines(
                "export default interface Bar {",
                "    baz(): void;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("Bar");
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.INTERFACE);
    }

    @Test
    public void exportDefaultAnonymousClass_notDetected() {
        List<String> ls = lines(
                "export default class {",
                "    bar(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).isEmpty();
    }

    @Test
    public void exportDefaultFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/export-default.ts");
        TypeScriptFileModel model = scanner.scan("export-default", "export-default.ts", ls);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("DefaultService");
        assertThat(type.kind()).isEqualTo(TypeScriptTypeKind.CLASS);
        assertThat(type.id()).isEqualTo("export-default.DefaultService");
        assertThat(type.members()).extracting(TypeScriptMember::name).containsExactly("doWork");
        assertThat(type.fields()).extracting(TypeScriptField::name).containsExactly("http");
    }

    // ------------------------------------------------------------------
    // §3.2: BOM
    // ------------------------------------------------------------------

    @Test
    public void bomOnLine0_classDetected() {
        List<String> ls = lines(
                "\uFEFFimport { X } from 'x';",
                "export class Foo {",
                "    bar(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        assertThat(model.types().get(0).name()).isEqualTo("Foo");
        assertThat(model.hasImports()).isTrue();
    }

    @Test
    public void bomOnLine0_importDetected() {
        List<String> ls = lines(
                "\uFEFFimport { Component } from '@angular/core';",
                "export class App {",
                "    run(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.hasImports()).isTrue();
        assertThat(model.imports()).hasSize(1);
    }

    @Test
    public void bomFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/bom.ts");
        // The BOM is on line 0; after normalization the import must be visible
        assertThat(ls.get(0)).startsWith("\uFEFF");
        TypeScriptFileModel model = scanner.scan("bom", "bom.ts", ls);

        assertThat(model.hasImports()).isTrue();
        assertThat(model.types()).hasSize(1);
        assertThat(model.types().get(0).name()).isEqualTo("BomComponent");
    }

    @Test
    public void noBom_normalBehavior() {
        List<String> ls = lines(
                "import { X } from 'x';",
                "export class Foo {",
                "    bar(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.hasImports()).isTrue();
        assertThat(model.types()).hasSize(1);
    }

    // ------------------------------------------------------------------
    // §3.3: Multi-line type headers
    // ------------------------------------------------------------------

    @Test
    public void multiLineHeader_extendsAndImplements() {
        List<String> ls = lines(
                "class MultiHeader",
                "    extends Base",
                "    implements IFoo, IBar",
                "{",
                "    doIt(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("MultiHeader");
        assertThat(type.extendsTypes()).containsExactly("Base");
        assertThat(type.implementsTypes()).containsExactly("IFoo", "IBar");
    }

    @Test
    public void multiLineHeader_extendsOnly() {
        List<String> ls = lines(
                "class Foo",
                "    extends Bar",
                "{"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        assertThat(model.types().get(0).extendsTypes()).containsExactly("Bar");
        assertThat(model.types().get(0).implementsTypes()).isEmpty();
    }

    @Test
    public void multiLineHeader_maxFiveLines() {
        // 6 lines before the brace: only the first 5 are joined
        List<String> ls = lines(
                "class Foo",
                "    extends",
                "    Base",
                "    implements",
                "    IFoo",
                "    IBar",
                "{"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        // The join of the first 5 lines: "class Foo extends Base implements IFoo"
        // "IBar" is on line 5 (index 5) which is beyond the 5-line window
        assertThat(model.types().get(0).extendsTypes()).containsExactly("Base");
        assertThat(model.types().get(0).implementsTypes()).containsExactly("IFoo");
    }

    @Test
    public void singleLineHeader_stillWorks() {
        List<String> ls = lines(
                "class Foo extends Bar implements IFoo, IBar {",
                "    doIt(): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);

        assertThat(model.types()).hasSize(1);
        assertThat(model.types().get(0).extendsTypes()).containsExactly("Bar");
        assertThat(model.types().get(0).implementsTypes()).containsExactly("IFoo", "IBar");
    }

    @Test
    public void multiLineHeaderFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/multiline-header.ts");
        TypeScriptFileModel model = scanner.scan("multiline-header", "multiline-header.ts", ls);

        assertThat(model.types()).hasSize(1);
        TypeScriptType type = model.types().get(0);
        assertThat(type.name()).isEqualTo("MultiHeader");
        assertThat(type.extendsTypes()).containsExactly("Base");
        assertThat(type.implementsTypes()).containsExactly("IFoo", "IBar");
    }

    // ------------------------------------------------------------------
    // §3.4: Field syntax
    // ------------------------------------------------------------------

    @Test
    public void fieldOptional_questionMark() {
        List<String> ls = lines(
                "class Foo {",
                "    bar?: string;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        List<TypeScriptField> fields = model.types().get(0).fields();
        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).name()).isEqualTo("bar");
        assertThat(fields.get(0).typeName()).isEqualTo("string");
    }

    @Test
    public void fieldDefiniteAssignment_bang() {
        List<String> ls = lines(
                "class Foo {",
                "    bar!: number;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        List<TypeScriptField> fields = model.types().get(0).fields();
        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).name()).isEqualTo("bar");
        assertThat(fields.get(0).typeName()).isEqualTo("number");
    }

    @Test
    public void fieldModifiers_allRecognized() {
        List<String> ls = lines(
                "class Foo {",
                "    readonly name: string;",
                "    override value: number;",
                "    abstract kind: string;",
                "    declare config: object;",
                "    static counter: number;",
                "    public visible: boolean;",
                "    private hidden: string;",
                "    protected shared: number;",
                "    accessor computed: string;",
                "    #priv: number;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        List<TypeScriptField> fields = model.types().get(0).fields();

        assertThat(fields).hasSize(10);
        assertThat(fields).extracting(TypeScriptField::name)
                .containsExactly("name", "value", "kind", "config", "counter",
                        "visible", "hidden", "shared", "computed", "#priv");
    }

    @Test
    public void fieldSyntaxFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/field-syntax.ts");
        TypeScriptFileModel model = scanner.scan("field-syntax", "field-syntax.ts", ls);

        List<TypeScriptField> fields = model.types().get(0).fields();
        assertThat(fields).hasSizeGreaterThanOrEqualTo(10);
        // All fields should have a non-null type
        assertThat(fields).allSatisfy(f -> assertThat(f.typeName()).isNotNull());
    }

    // ------------------------------------------------------------------
    // §3.4: Constructor param-properties
    // ------------------------------------------------------------------

    @Test
    public void constructorParamProperty_createsField() {
        List<String> ls = lines(
                "class Foo {",
                "    constructor(private http: HttpClient, public url: string) {",
                "        this.url = url;",
                "    }",
                "    get(): string {",
                "        return this.url;",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptType type = model.types().get(0);

        // The constructor member exists
        assertThat(type.members()).hasSize(2);
        assertThat(type.members().get(0).name()).isEqualTo("constructor");
        assertThat(type.members().get(0).kind()).isEqualTo(TypeScriptMemberKind.CONSTRUCTOR);

        // Param-properties become fields
        assertThat(type.fields())
                .extracting(TypeScriptField::name)
                .contains("http", "url");
        assertThat(type.fields())
                .filteredOn(f -> f.name().equals("http"))
                .extracting(TypeScriptField::typeName)
                .containsExactly("HttpClient");
    }

    @Test
    public void constructorWithoutModifiers_noFields() {
        List<String> ls = lines(
                "class Foo {",
                "    constructor(normal: number) {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptType type = model.types().get(0);

        // No param-properties → no fields from the constructor
        assertThat(type.fields()).isEmpty();
    }

    @Test
    public void constructorPropsFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/constructor-props.ts");
        TypeScriptFileModel model = scanner.scan("constructor-props", "constructor-props.ts", ls);
        TypeScriptType type = model.types().get(0);

        assertThat(type.fields())
                .extracting(TypeScriptField::name)
                .contains("http", "baseUrl");
        // "normal" has no modifier → not a field
        assertThat(type.fields()).extracting(TypeScriptField::name)
                .doesNotContain("normal");
    }

    // ------------------------------------------------------------------
    // §3.4: Rest params
    // ------------------------------------------------------------------

    @Test
    public void restParam_typePreserved() {
        List<String> ls = lines(
                "class Foo {",
                "    log(...args: string[]): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptMember member = model.types().get(0).members().get(0);

        assertThat(member.params()).hasSize(1);
        TypeScriptParam param = member.params().get(0);
        assertThat(param.name()).isEqualTo("args");
        assertThat(param.typeName()).isEqualTo("string[]");
        assertThat(param.rest()).isTrue();
    }

    @Test
    public void restParamFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/rest-param.ts");
        TypeScriptFileModel model = scanner.scan("rest-param", "rest-param.ts", ls);

        TypeScriptMember log = model.types().get(0).members().get(0);
        assertThat(log.params().get(0).rest()).isTrue();
        assertThat(log.params().get(0).typeName()).isEqualTo("string[]");

        TypeScriptMember apply = model.types().get(0).members().get(1);
        assertThat(apply.params()).hasSize(2);
        assertThat(apply.params().get(1).rest()).isTrue();
        assertThat(apply.params().get(1).typeName()).isEqualTo("number[]");
    }

    // ------------------------------------------------------------------
    // §3.4: Destructured params
    // ------------------------------------------------------------------

    @Test
    public void destructuredParam_typeOnObject() {
        List<String> ls = lines(
                "class Foo {",
                "    apply({ a, b }: Options): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptMember member = model.types().get(0).members().get(0);

        assertThat(member.params()).hasSize(1);
        TypeScriptParam param = member.params().get(0);
        assertThat(param.typeName()).isEqualTo("Options");
    }

    @Test
    public void destructuredArrayParam_typeOnTuple() {
        List<String> ls = lines(
                "class Foo {",
                "    apply([x, y]: [number, number]): void {",
                "    }",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        TypeScriptMember member = model.types().get(0).members().get(0);

        assertThat(member.params()).hasSize(1);
        assertThat(member.params().get(0).typeName()).isEqualTo("[number, number]");
    }

    @Test
    public void destructuredParamFixture_fileLevel() {
        List<String> ls = readFixture("ts/hardening/destructured-param.ts");
        TypeScriptFileModel model = scanner.scan("destructured-param", "destructured-param.ts", ls);

        // The Options interface
        assertThat(model.types()).anySatisfy(t -> {
            if (t.name().equals("Options")) {
                assertThat(t.kind()).isEqualTo(TypeScriptTypeKind.INTERFACE);
            }
        });

        // The service
        TypeScriptType service = model.types().stream()
                .filter(t -> t.name().equals("DestructuredService"))
                .findFirst().orElseThrow();
        assertThat(service.members()).hasSize(2);
        assertThat(service.members().get(0).params().get(0).typeName()).isEqualTo("Options");
        assertThat(service.members().get(1).params().get(0).typeName()).isEqualTo("[number, number]");
    }

    // ------------------------------------------------------------------
    // §3.5: Robustness
    // ------------------------------------------------------------------

    @Test
    public void emptyFile_noException() {
        assertThatCode(() -> scanner.scan("mod", "mod.ts", List.of()))
                .doesNotThrowAnyException();
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", List.of());
        assertThat(model.types()).isEmpty();
        assertThat(model.functions()).isEmpty();
        assertThat(model.hasImports()).isFalse();
    }

    @Test
    public void commentsOnlyFile_noException() {
        List<String> ls = readFixture("ts/hardening/comments-only.ts");
        assertThatCode(() -> scanner.scan("mod", "mod.ts", ls))
                .doesNotThrowAnyException();
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        assertThat(model.types()).isEmpty();
        assertThat(model.functions()).isEmpty();
    }

    @Test
    public void unbalancedBraces_noException_endLineIsFileEnd() {
        List<String> ls = readFixture("ts/hardening/unbalanced.ts");
        assertThatCode(() -> scanner.scan("mod", "mod.ts", ls))
                .doesNotThrowAnyException();
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        assertThat(model.types()).hasSize(1);
        // Unbalanced: endLine should be the file end
        assertThat(model.types().get(0).endLine()).isEqualTo(ls.size());
    }

    @Test
    public void missingClosingBrace_noException() {
        List<String> ls = lines(
                "class Foo {",
                "    bar(): void {",
                "        console.log('x');"
        );
        assertThatCode(() -> scanner.scan("mod", "mod.ts", ls))
                .doesNotThrowAnyException();
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        assertThat(model.types()).hasSize(1);
        assertThat(model.types().get(0).endLine()).isEqualTo(ls.size());
    }

    @Test
    public void cyclicExtends_terminates() {
        List<String> ls = readFixture("ts/hardening/cyclic-extends.ts");
        assertThatCode(() -> scanner.scan("mod", "mod.ts", ls))
                .doesNotThrowAnyException();
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        assertThat(model.types()).hasSize(2);
        // Both types should have their extends clause parsed
        assertThat(model.types().get(0).extendsTypes()).containsExactly("CyclicB");
        assertThat(model.types().get(1).extendsTypes()).containsExactly("CyclicA");
    }

    // ------------------------------------------------------------------
    // §3.5: any / unknown / type-params (scanner level: fields with these types)
    // ------------------------------------------------------------------

    @Test
    public void fieldWithTypeAny_typePreserved() {
        // The scanner preserves the raw type text; the graph layer drops it
        List<String> ls = lines(
                "class Foo {",
                "    bar: any;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        List<TypeScriptField> fields = model.types().get(0).fields();
        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).name()).isEqualTo("bar");
        assertThat(fields.get(0).typeName()).isEqualTo("any");
    }

    @Test
    public void fieldWithTypeUnknown_typePreserved() {
        List<String> ls = lines(
                "class Foo {",
                "    bar: unknown;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        List<TypeScriptField> fields = model.types().get(0).fields();
        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).name()).isEqualTo("bar");
        assertThat(fields.get(0).typeName()).isEqualTo("unknown");
    }

    @Test
    public void fieldWithTypeParam_typePreserved() {
        List<String> ls = lines(
                "class Foo<T> {",
                "    bar: T;",
                "}"
        );
        TypeScriptFileModel model = scanner.scan("mod", "mod.ts", ls);
        List<TypeScriptField> fields = model.types().get(0).fields();
        assertThat(fields).hasSize(1);
        assertThat(fields.get(0).name()).isEqualTo("bar");
        assertThat(fields.get(0).typeName()).isEqualTo("T");
    }
}
