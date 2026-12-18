package de.spraener.prjxp.lptypescript.graph;

import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptFileModel;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptImport;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptMemberIds;
import de.spraener.prjxp.lptypescript.syntax.TypeScriptStructureScanner;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests for {@link TypeScriptCallResolver}: the five resolution stages with positive and
 * negative cases, driven by the {@code ts/graph/calls/} fixtures and inline sources.
 */
public class TypeScriptCallResolverTest {

    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    private File fixture(String name) {
        return new File(TypeScriptCallResolverTest.class.getResource("/ts/graph/calls/" + name).getFile());
    }

    /** Scans the fixture at {@code name}; the fixture path is used as the project-relative file. */
    private TypeScriptSourceFile sourceFromFixture(String name) throws Exception {
        File f = fixture(name);
        List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        TypeScriptFileModel model = scanner.scan(TypeScriptMemberIds.moduleName(f), f.getName(), lines);
        return new TypeScriptSourceFile(model, name);
    }

    /**
     * Builds the call resolver from the given fixtures; the fixture path (e.g.
     * {@code base.ts}) is used as the project-relative file.
     */
    private TypeScriptCallResolver resolverFromFixtures(String... names) throws Exception {
        List<TypeScriptSourceFile> sources = new ArrayList<>();
        for (String name : names) {
            sources.add(sourceFromFixture(name));
        }
        return resolver(sources.toArray(new TypeScriptSourceFile[0]));
    }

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

    private static TypeScriptCallResolver resolver(TypeScriptSourceFile... sources) {
        List<TypeScriptSourceFile> list = List.of(sources);
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(list);
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(list, allImports(sources));
        return new TypeScriptCallResolver(index, new TypeScriptTypeResolver(index, importIndex), importIndex);
    }

    // ------------------------------------------------------------------
    // The full calls/ fixture set
    // ------------------------------------------------------------------

    @Test
    public void callsFixture_emitsExpectedCallEdges() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "base.ts", "calculator.ts", "service.ts", "strings.ts").resolve();

        assertThat(edges).containsExactly(
                // stage 1: this.check() and check() in add
                new GraphEdge("calculator.Calculator.add", "calculator.Calculator.check", EdgeType.CALL, false),
                // stage 3: const c: Calculator + c.add(1, 2) in compute
                new GraphEdge("calculator.Calculator.compute", "calculator.Calculator.add", EdgeType.CALL, false),
                // stage 4: new Calculator() in compute
                new GraphEdge("calculator.Calculator.compute", "calculator.Calculator.constructor", EdgeType.CALL, false),
                // stage 2: super.log("init") in the constructor
                new GraphEdge("calculator.Calculator.constructor", "base.Base.log", EdgeType.CALL, false),
                // stage 3: field private calc: Calculator + this.calc.add(1, 2) in run
                new GraphEdge("service.Service.run", "calculator.Calculator.add", EdgeType.CALL, false),
                // stage 5: Calculator.reset() in run
                new GraphEdge("service.Service.run", "calculator.Calculator.reset", EdgeType.CALL, false));
    }

    @Test
    public void callsFixture_stringsFile_yieldsNoCallEdges() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures("strings.ts").resolve();

        assertThat(edges).isEmpty();
    }

    @Test
    public void callsFixture_noSelfEdges() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "base.ts", "calculator.ts", "service.ts", "strings.ts").resolve();

        assertThat(edges).noneMatch(e -> e.source().equals(e.target()));
    }

    @Test
    public void callsFixture_allEdgesAreCallType() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "base.ts", "calculator.ts", "service.ts", "strings.ts").resolve();

        assertThat(edges).isNotEmpty();
        assertThat(edges).allSatisfy(e -> assertThat(e.type()).isEqualTo(EdgeType.CALL));
    }

    // ------------------------------------------------------------------
    // Stage 1: unqualified / this, project fallback
    // ------------------------------------------------------------------

    @Test
    public void stage1_thisCall_resolvesInOwnType() {
        TypeScriptSourceFile f = source("s1.ts", """
                export class S1 {
                  helper(): void {
                  }
                  run(): void {
                    this.helper();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s1.S1.run", "s1.S1.helper", EdgeType.CALL, false));
    }

    @Test
    public void stage1_thisCall_resolvesInSupertype() {
        TypeScriptSourceFile base = source("s1base.ts", """
                export class S1Base {
                  helper(): void {
                  }
                }
                """);
        TypeScriptSourceFile impl = source("s1.ts", """
                import { S1Base } from './s1base';
                export class S1 extends S1Base {
                  run(): void {
                    this.helper();
                  }
                }
                """);

        assertThat(resolver(base, impl).resolve()).containsExactly(
                new GraphEdge("s1.S1.run", "s1base.S1Base.helper", EdgeType.CALL, false));
    }

    @Test
    public void stage1_unqualifiedCall_projectFallbackToUniqueFunction() {
        TypeScriptSourceFile f = source("s1.ts", """
                export function helper()
                {
                }
                export class S1 {
                  run(): void {
                    helper();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s1.S1.run", "s1.helper", EdgeType.CALL, false));
    }

    @Test
    public void stage1_unqualifiedCall_ambiguousProjectWide_noEdge() {
        TypeScriptSourceFile a = source("a.ts", """
                export function helper()
                {
                }
                """);
        TypeScriptSourceFile b = source("b.ts", """
                export function helper()
                {
                }
                """);
        TypeScriptSourceFile c = source("c.ts", """
                export class C {
                  run(): void {
                    helper();
                  }
                }
                """);

        assertThat(resolver(a, b, c).resolve()).isEmpty();
    }

    @Test
    public void stage1_thisInFreeFunction_noEdge() {
        TypeScriptSourceFile f = source("s1.ts", """
                export function run()
                {
                  this.helper();
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Stage 2: super
    // ------------------------------------------------------------------

    @Test
    public void stage2_superCall_resolvesInSupertype() {
        TypeScriptSourceFile base = source("s2base.ts", """
                export class S2Base {
                  log(msg: string): void {
                  }
                }
                """);
        TypeScriptSourceFile impl = source("s2.ts", """
                import { S2Base } from './s2base';
                export class S2 extends S2Base {
                  run(): void {
                    super.log("x");
                  }
                }
                """);

        assertThat(resolver(base, impl).resolve()).containsExactly(
                new GraphEdge("s2.S2.run", "s2base.S2Base.log", EdgeType.CALL, false));
    }

    @Test
    public void stage2_superCall_memberNotInChain_noEdge() {
        TypeScriptSourceFile base = source("s2base.ts", """
                export class S2Base {
                  other(): void {
                  }
                }
                """);
        TypeScriptSourceFile impl = source("s2.ts", """
                import { S2Base } from './s2base';
                export class S2 extends S2Base {
                  run(): void {
                    super.log("x");
                  }
                }
                """);

        assertThat(resolver(base, impl).resolve()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Stage 3: local / parameter / field receivers
    // ------------------------------------------------------------------

    @Test
    public void stage3_parameterReceiver_resolves() {
        TypeScriptSourceFile f = source("s3.ts", """
                export class Calc {
                  add(a: number, b: number): number {
                    return a + b;
                  }
                }
                export class Use {
                  run(calc: Calc): void {
                    calc.add(1, 2);
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s3.Use.run", "s3.Calc.add", EdgeType.CALL, false));
    }

    @Test
    public void stage3_localReceiver_resolves() {
        TypeScriptSourceFile f = source("s3.ts", """
                export class Calc {
                  add(a: number, b: number): number {
                    return a + b;
                  }
                }
                export class Use {
                  run(): void {
                    const calc: Calc = new Calc();
                    calc.add(1, 2);
                  }
                }
                """);

        // stage 3 for calc.add; stage 4 for new Calc() (no constructor member → type node)
        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s3.Use.run", "s3.Calc", EdgeType.CALL, false),
                new GraphEdge("s3.Use.run", "s3.Calc.add", EdgeType.CALL, false));
    }

    @Test
    public void stage3_fieldReceiver_viaThis_resolves() {
        TypeScriptSourceFile f = source("s3.ts", """
                export class Calc {
                  add(a: number, b: number): number {
                    return a + b;
                  }
                }
                export class Use {
                  private calc: Calc;
                  run(): void {
                    this.calc.add(1, 2);
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s3.Use.run", "s3.Calc.add", EdgeType.CALL, false));
    }

    @Test
    public void stage3_unresolvableReceiverType_noEdge() {
        TypeScriptSourceFile f = source("s3.ts", """
                export class Use {
                  run(calc: Foreign): void {
                    calc.add(1, 2);
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Stage 4: constructor calls
    // ------------------------------------------------------------------

    @Test
    public void stage4_newWithConstructorMember_targetsConstructor() {
        TypeScriptSourceFile f = source("s4.ts", """
                export class G {
                  constructor() {
                  }
                  run(): void {
                    const g = new G();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s4.G.run", "s4.G.constructor", EdgeType.CALL, false));
    }

    @Test
    public void stage4_newWithoutConstructorMember_targetsTypeNode() {
        TypeScriptSourceFile f = source("s4.ts", """
                export class G {
                  run(): void {
                    const g = new G();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s4.G.run", "s4.G", EdgeType.CALL, false));
    }

    @Test
    public void stage4_newOfUnresolvableType_noEdge() {
        TypeScriptSourceFile f = source("s4.ts", """
                export class G {
                  run(): void {
                    const g = new Foreign();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Stage 5: type-name and namespace receivers
    // ------------------------------------------------------------------

    @Test
    public void stage5_typeNameReceiver_resolves() {
        TypeScriptSourceFile f = source("s5.ts", """
                export class I {
                  reset(): void {
                  }
                  run(): void {
                    I.reset();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).containsExactly(
                new GraphEdge("s5.I.run", "s5.I.reset", EdgeType.CALL, false));
    }

    @Test
    public void stage5_importedTypeNameReceiver_resolves() {
        TypeScriptSourceFile mod = source("s5mod.ts", """
                export class M {
                  reset(): void {
                  }
                }
                """);
        TypeScriptSourceFile user = source("s5.ts", """
                import { M } from './s5mod';
                export class U {
                  run(): void {
                    M.reset();
                  }
                }
                """);

        assertThat(resolver(mod, user).resolve()).containsExactly(
                new GraphEdge("s5.U.run", "s5mod.M.reset", EdgeType.CALL, false));
    }

    @Test
    public void stage5_namespaceReceiver_uniqueMember_resolves() {
        TypeScriptSourceFile mod = source("s5mod.ts", """
                export class M {
                  foo(): void {
                  }
                }
                """);
        TypeScriptSourceFile user = source("s5.ts", """
                import * as NS from './s5mod';
                export class U {
                  run(): void {
                    NS.foo();
                  }
                }
                """);

        assertThat(resolver(mod, user).resolve()).containsExactly(
                new GraphEdge("s5.U.run", "s5mod.M.foo", EdgeType.CALL, false));
    }

    @Test
    public void stage5_namespaceReceiver_ambiguousMember_noEdge() {
        TypeScriptSourceFile mod = source("s5mod.ts", """
                export class M {
                  foo(): void {
                  }
                }
                export class N {
                  foo(): void {
                  }
                }
                """);
        TypeScriptSourceFile user = source("s5.ts", """
                import * as NS from './s5mod';
                export class U {
                  run(): void {
                    NS.foo();
                  }
                }
                """);

        assertThat(resolver(mod, user).resolve()).isEmpty();
    }

    // ------------------------------------------------------------------
    // Negative rules
    // ------------------------------------------------------------------

    @Test
    public void untypedReceiver_noEdge() {
        TypeScriptSourceFile f = source("neg.ts", """
                export class N {
                  run(obj): void {
                    obj.unknown();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    @Test
    public void callInsideStringOrComment_noEdge() {
        TypeScriptSourceFile f = source("neg.ts", """
                export class N {
                  quoted(): void {
                    const s = "foo.bar()";
                    const t = 'baz.qux()';
                    const u = `tpl.waldo()`;
                    // comment.call()
                    /* block.call() */
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    @Test
    public void chainContinuation_onlyFirstStage() {
        // a.b().c() yields at most a.b; b does not exist, so no edge at all
        TypeScriptSourceFile f = source("neg.ts", """
                export class N {
                  chained(a: N): void {
                    a.b().c();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    @Test
    public void selfEdge_dropped() {
        TypeScriptSourceFile f = source("neg.ts", """
                export class N {
                  self(): void {
                    this.self();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    @Test
    public void constructorDelegation_thisCall_noEdge() {
        // "this(...)" is discarded by the keyword exclusion; no edge
        TypeScriptSourceFile f = source("neg.ts", """
                export class N {
                  constructor() {
                    this();
                  }
                }
                """);

        assertThat(resolver(f).resolve()).isEmpty();
    }

    @Test
    public void emptyProject_emptyResult() {
        assertThat(resolver().resolve()).isEmpty();
    }
}
