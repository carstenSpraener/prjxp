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
 * Tests for {@link TypeScriptEdgeResolver}, driven by the {@code ts/graph/edges/} fixtures:
 * the six structural edge types with positive and negative cases (primitives, foreign
 * types, ambiguous names, self edges, type aliases).
 */
public class TypeScriptEdgeResolverTest {

    private final TypeScriptStructureScanner scanner = new TypeScriptStructureScanner();

    private File fixture(String name) {
        return new File(TypeScriptEdgeResolverTest.class.getResource("/ts/graph/edges/" + name).getFile());
    }

    /** Scans the fixture at {@code name}; the fixture path is used as the project-relative file. */
    private TypeScriptSourceFile sourceFromFixture(String name) throws Exception {
        File f = fixture(name);
        List<String> lines = Files.readAllLines(f.toPath(), StandardCharsets.UTF_8);
        TypeScriptFileModel model = scanner.scan(TypeScriptMemberIds.moduleName(f), f.getName(), lines);
        return new TypeScriptSourceFile(model, name);
    }

    /**
     * Builds the edge resolver from the given fixtures; the fixture path (e.g.
     * {@code impl.ts}, {@code ambiguous/use.ts}) is used as the project-relative file.
     */
    private TypeScriptEdgeResolver resolverFromFixtures(String... names) throws Exception {
        List<TypeScriptSourceFile> sources = new ArrayList<>();
        for (String name : names) {
            sources.add(sourceFromFixture(name));
        }
        List<TypeScriptImport> allImports = new ArrayList<>();
        for (TypeScriptSourceFile src : sources) {
            for (TypeScriptImport imp : src.model().imports()) {
                allImports.add(new TypeScriptImport(src.relFile(), imp.modulePath(), imp.defaultLocal(),
                        imp.namespaceLocal(), imp.namedLocalToImported(), imp.typeOnly()));
            }
        }
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(sources);
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(sources, allImports);
        return new TypeScriptEdgeResolver(index, new TypeScriptTypeResolver(index, importIndex));
    }

    // ------------------------------------------------------------------
    // The full edges/ fixture set
    // ------------------------------------------------------------------

    @Test
    public void edgesFixture_emitsAllSixEdgeTypes() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "base.ts", "impl.ts", "uses.ts",
                "ambiguous/a.ts", "ambiguous/b.ts", "ambiguous/use.ts").resolve();

        assertThat(edges).containsExactly(
                new GraphEdge("impl.Circle", "base.Base", EdgeType.EXTENDS, false),
                new GraphEdge("impl.Circle", "base.Shape", EdgeType.IMPLEMENTS, false),
                new GraphEdge("impl.Circle", "base.Point", EdgeType.FIELD, false),
                new GraphEdge("uses.Uses", "impl.Circle", EdgeType.FIELD, false),
                new GraphEdge("uses.Uses", "uses.Node", EdgeType.FIELD, false),
                new GraphEdge("uses.Uses.scale", "impl.Circle", EdgeType.PARAM, false),
                new GraphEdge("uses.Uses.scale", "impl.Circle", EdgeType.RETURN, false),
                new GraphEdge("uses.Uses", "impl.Circle", EdgeType.GENERIC_ARG, false));
    }

    @Test
    public void edgesFixture_neverEmitsImportEdges() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "base.ts", "impl.ts", "uses.ts",
                "ambiguous/a.ts", "ambiguous/b.ts", "ambiguous/use.ts").resolve();

        assertThat(edges).noneMatch(e -> e.type() == EdgeType.IMPORT);
    }

    @Test
    public void edgesFixture_noEdgeToForeignTypes() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "base.ts", "impl.ts", "uses.ts",
                "ambiguous/a.ts", "ambiguous/b.ts", "ambiguous/use.ts").resolve();

        assertThat(edges).noneMatch(e -> e.target().contains("HTMLElement"));
        assertThat(edges).noneMatch(e -> e.target().contains("Promise"));
    }

    @Test
    public void edgesFixture_ambiguousHelperWithoutImport_yieldsNoEdge() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures(
                "ambiguous/a.ts", "ambiguous/b.ts", "ambiguous/use.ts").resolve();

        assertThat(edges).isEmpty();
    }

    @Test
    public void edgesFixture_selfEdgeIsDropped() throws Exception {
        List<GraphEdge> edges = resolverFromFixtures("uses.ts").resolve();

        assertThat(edges).noneMatch(e -> e.source().equals(e.target()));
        // the field `node: Node` of Uses still resolves to the same-file Node type
        assertThat(edges).contains(new GraphEdge("uses.Uses", "uses.Node", EdgeType.FIELD, false));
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

    private static TypeScriptEdgeResolver resolver(TypeScriptSourceFile... sources) {
        List<TypeScriptSourceFile> list = List.of(sources);
        TypeScriptSymbolIndex index = TypeScriptSymbolIndex.of(list);
        TypeScriptImportIndex importIndex = TypeScriptImportIndex.of(list, allImports(sources));
        return new TypeScriptEdgeResolver(index, new TypeScriptTypeResolver(index, importIndex));
    }

    @Test
    public void repeatedReferencesToTheSameType_deduplicateToOneEdge() throws Exception {
        // two fields of the same type must yield one FIELD edge
        TypeScriptSourceFile impl = sourceFromFixture("impl.ts");
        TypeScriptSourceFile dup = source("dup.ts", """
                import { Circle } from './impl';

                export class Dup {
                  a: Circle;
                  b: Circle;
                }
                """);

        List<GraphEdge> edges = resolver(impl, dup).resolve();

        assertThat(edges).filteredOn(e -> e.type() == EdgeType.FIELD)
                .containsExactly(new GraphEdge("dup.Dup", "impl.Circle", EdgeType.FIELD, false));
    }

    // ------------------------------------------------------------------
    // Enum and type-alias targets
    // ------------------------------------------------------------------

    @Test
    public void enumTarget_yieldsFieldEdge() {
        TypeScriptSourceFile f = source("enumtarget.ts", """
                export enum Color {
                  RED,
                  GREEN
                }

                export class Widget {
                  color: Color;
                }
                """);

        List<GraphEdge> edges = resolver(f).resolve();

        assertThat(edges).containsExactly(
                new GraphEdge("enumtarget.Widget", "enumtarget.Color", EdgeType.FIELD, false));
    }

    @Test
    public void typeAliasTarget_yieldsNoEdge() {
        TypeScriptSourceFile f = source("aliastarget.ts", """
                export type Name = string;

                export class Widget {
                  name: Name;
                }
                """);

        List<GraphEdge> edges = resolver(f).resolve();

        assertThat(edges).isEmpty();
    }
}
