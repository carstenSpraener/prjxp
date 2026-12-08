package de.spraener.prjxp.lptypescript;

import de.spraener.prjxp.common.model.PxChunk;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

public class TypeScriptCodeChunkerTests {

    @TempDir
    Path tempDir;

    TypeScriptCodeChunker uut;

    @BeforeEach
    public void setUp() {
        uut = new TypeScriptCodeChunker(1300, 100);
    }

    @Test
    public void testSimpleClass() throws Exception {
        List<PxChunk> chunkList = chunkTypeScriptCode("/ts/simple-test.ts");
        Assertions.assertThat(chunkList)
                .isNotEmpty()
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent.ngOnInit"))
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent.ngOnInit.jsdoc"))
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent.loadConfiguration"))
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent.loadConfiguration.jsdoc"))
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent.toggleSidenav"))
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent.toggleSidenav.jsdoc"))
                .anyMatch(c -> c.getId().equals("simple-test.AppComponent"))
        ;
        String classFrame = combine(chunkList, c->hasCodeSection(c,"classFrame"));
        Assertions.assertThat(classFrame)
                .contains("export class AppComponent implements OnInit {")
                .contains("private titleService = inject(Title);")
                .contains("public readonly sidenavState$ = new BehaviorSubject<'opened' | 'closed'>('opened');")
                .contains("gOnInit(): void;")
                .contains("private loadConfiguration(): void;")
                .contains("public toggleSidenav(): void;")
                .endsWith("}\n")
                ;
    }

    @Test
    public void testRealExample() throws Exception {
        List<PxChunk> chunkList = chunkTypeScriptCode("/ts/benutzer-data-service.ts");
        Assertions.assertThat(chunkList)
                .isNotEmpty()
                .anyMatch(c -> hasCodeSection(c,"imports"))
                .anyMatch(c -> hasCodeSection(c,"method"))
                .anyMatch(c -> hasCodeSection(c,"classFrame"))
                .anyMatch( c -> hasIDContaining(c, "resetApiStatus"))
                ;
        String classFrame = combine(chunkList, c->hasCodeSection(c,"classFrame"));
        Assertions.assertThat(classFrame)
                .contains("public getRegionalbereiche(): SelectItem[];")
        ;

        String methodImpl = combine(chunkList, c -> hasCodeSection(c,"method") && hasIDContaining(c, "resetApiStatus"));
        Assertions.assertThat(methodImpl)
                .contains("public resetApiStatus():void {")
                .contains("this.apiStatusSubject.next(null);")
                .contains("this.updateBlockedStatusApiSubject.next(null);")
                .endsWith("}\n")
                ;

        methodImpl = combine(chunkList, c -> hasCodeSection(c,"method") && hasIDContaining(c, "updateUserBlockedStatus"));
        Assertions.assertThat(methodImpl)
                .contains("public updateUserBlockedStatus(benutzer: Benutzer) {")
                .contains("this.httpClient.post(this.URL_UPDATE_BENUTZER_BLOCKED, benutzer).subscribe((response: Benutzer) => {")
                .contains("}, err => {")
                .endsWith("}\n")
        ;
    }

    @Test
    public void testControlFlowBlocksAreNotChunkedAsMethods() throws Exception {
        List<PxChunk> chunkList = chhunkTypeScriptString("""
                export class MetricCardComponent {
                  get percentage(): number {
                    if (this.maxValue && this.value) {
                      return 1;
                    }
                    if (this.unit === 'GB') {
                      return 2;
                    }
                    return 0;
                  }
                }
                """);

        List<String> ids = chunkList.stream().map(PxChunk::getId).toList();
        Assertions.assertThat(ids).doesNotHaveDuplicates();
        Assertions.assertThat(ids).noneMatch(id -> id.endsWith(".if"));
    }

    @Test
    public void testGlobalFunction() throws Exception {

    }

    /**
     * Parity guard: the frozen chunk id list of the {@code simple-test.ts} fixture,
     * byte-identical to the host implementation's output.
     */
    @Test
    public void testFrozenIds_simpleTest() throws Exception {
        List<String> ids = chunkTypeScriptCode("/ts/simple-test.ts").stream().map(PxChunk::getId).toList();
        Assertions.assertThat(ids).containsExactly(
                "simple-test.AppComponent",
                "simple-test.imports",
                "simple-test.AppComponent.ngOnInit.jsdoc",
                "simple-test.AppComponent.ngOnInit",
                "simple-test.AppComponent.loadConfiguration.jsdoc",
                "simple-test.AppComponent.loadConfiguration",
                "simple-test.AppComponent.toggleSidenav.jsdoc",
                "simple-test.AppComponent.toggleSidenav"
        );
    }

    /**
     * Parity guard: the frozen chunk id list of the {@code benutzer-data-service.ts} fixture,
     * byte-identical to the host implementation's output.
     */
    @Test
    public void testFrozenIds_benutzerDataService() throws Exception {
        List<String> ids = chunkTypeScriptCode("/ts/benutzer-data-service.ts").stream().map(PxChunk::getId).toList();
        Assertions.assertThat(ids).containsExactly(
                "benutzer-data-service.SelectItem",
                "benutzer-data-service.Benutzer",
                "benutzer-data-service.BenutzerDataService",
                "benutzer-data-service.imports",
                "benutzer-data-service.BenutzerDataService.getRegionalbereiche.jsdoc",
                "benutzer-data-service.BenutzerDataService.getRegionalbereiche",
                "benutzer-data-service.BenutzerDataService.resetApiStatus.jsdoc",
                "benutzer-data-service.BenutzerDataService.resetApiStatus",
                "benutzer-data-service.BenutzerDataService.updateUserBlockedStatus.jsdoc",
                "benutzer-data-service.BenutzerDataService.updateUserBlockedStatus"
        );
    }

    private boolean hasCodeSection(PxChunk c, String codeSectionName) {
        return codeSectionName.equals(c.getMetadata().get(TypeScriptCodeChunker.MDKEY_CODESECTION));
    }

    private boolean hasIDContaining(PxChunk c, String idSubString) {
        return c.getId().contains(idSubString);
    }

    private List<PxChunk> chunkTypeScriptCode(String name) {
        String srcFileName = getClass().getResource(name).getFile();
        Stream<PxChunk> chunks = uut.chunk(new File(srcFileName));
        List<PxChunk> chunkList = chunks.toList();
        return chunkList;
    }

    private List<PxChunk> chhunkTypeScriptString(String code) throws Exception {
        File tmp = File.createTempFile("example", ".ts", tempDir.toFile());
        Files.writeString(tmp.toPath(), code, StandardCharsets.UTF_8);
        tmp.deleteOnExit();
        return uut.chunk(tmp).toList();
    }

    @Test
    public void testMissingFileReturnsEmptyStream() {
        File missing = new File("src/test/tmp/definitely-missing-" + System.nanoTime() + ".ts");
        Assertions.assertThat(uut.chunk(missing).toList()).isEmpty();
    }

    @Test
    public void testClassWithJavadocAndMethodWithoutDoc() throws Exception {
        // Note: a blank line after each method — the scanner skips the line directly
        // following a method body (i = methodEndLine + loop increment), so consecutive
        // method declarations would be missed.
        List<PxChunk> chunkList = chhunkTypeScriptString("""
                /**
                 * The widget service.
                 */
                export class WidgetService {
                  /**
                   * Loads the widget.
                   */
                  loadWidget(): void {
                    console.log("load");
                  }

                  saveWidget(): void {
                    console.log("save");
                  }
                }
                """);

        Assertions.assertThat(chunkList)
                .anyMatch(c -> c.getId().endsWith(".WidgetService")
                        && hasCodeSection(c, "classFrame")
                        && c.getContent().contains("The widget service."))
                .anyMatch(c -> c.getId().endsWith(".WidgetService.loadWidget.jsdoc")
                        && hasCodeSection(c, "methodDoc")
                        && c.getContent().contains("Loads the widget."))
                .anyMatch(c -> c.getId().endsWith(".WidgetService.saveWidget")
                        && hasCodeSection(c, "method")
                        && c.getContent().contains("// Method saveWidget in class WidgetService")
                        && c.getContent().contains("console.log(\"save\")"))
        ;
    }

    @Test
    public void testTopLevelFunctions() throws Exception {
        // FUNCTION_PATTERN uses matches(), so the declaration line must end with ')':
        // no return-type annotation and the opening brace on the next line.
        List<PxChunk> chunkList = chhunkTypeScriptString("""
                /**
                 * Adds two numbers.
                 */
                export function add(a: number, b: number)
                {
                  return a + b;
                }

                function subtract(a: number, b: number)
                {
                  return a - b;
                }
                """);

        Assertions.assertThat(chunkList)
                .anyMatch(c -> c.getId().endsWith(".add")
                        && hasCodeSection(c, "method")
                        && c.getContent().contains("return a + b;"))
                .anyMatch(c -> c.getId().endsWith(".add.jsdoc")
                        && hasCodeSection(c, "methodDoc")
                        && c.getContent().contains("Adds two numbers."))
                .anyMatch(c -> c.getId().endsWith(".subtract")
                        && hasCodeSection(c, "method")
                        && c.getContent().contains("return a - b;"))
        ;
    }

    @Test
    public void testTruncatedFileStillProducesChunks() throws Exception {
        // Missing closing braces: the class/method end-line scanners fall back to the
        // end of the file instead of looping forever.
        List<PxChunk> chunkList = chhunkTypeScriptString("""
                export class Broken {
                  bar(): void {
                    console.log("x");
                """);

        Assertions.assertThat(chunkList)
                .anyMatch(c -> c.getId().endsWith(".Broken") && hasCodeSection(c, "classFrame"))
                .anyMatch(c -> c.getId().endsWith(".Broken.bar") && hasCodeSection(c, "method"))
        ;
    }

    /**
     * Inline replacement for the host's {@code PxChunkTestUtil.combine} (the plugin module
     * must not depend on chunk-norris): filter the chunks, combine them, return the content.
     */
    private String combine(List<PxChunk> chunkList, Predicate<PxChunk> filter) {
        List<PxChunk> relevantChunks = new ArrayList<>();
        chunkList.stream()
                .filter(filter)
                .forEach(c -> relevantChunks.add(c));
        PxChunk combined = PxChunk.combine(relevantChunks);
        return combined.getContent();
    }
}
