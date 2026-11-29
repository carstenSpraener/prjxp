package de.spraener.prjxp.gldrtrvr.javadoc;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.NodeList;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.body.VariableDeclarator;
import com.github.javaparser.ast.type.ClassOrInterfaceType;
import com.github.javaparser.ast.type.VoidType;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.errorlog.PxLogService;
import de.spraener.prjxp.common.store.PxChunkDao;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.gldrtrvr.GldRtrvrQuestioner;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for {@link JavaDocEnricher} — no Spring context, no network, no real LLM calls.
 *
 * <p>Strategy:
 * <ul>
 *   <li>{@code toPxChunkID} is pure AST logic (JavaParser) and is tested exhaustively;
 *       only the constructor dependencies are mocked.</li>
 *   <li>{@code enrichProject} runs against {@code @TempDir} source trees whose package
 *       declarations match their directory layout. The LLM is mocked via
 *       {@code GldRtrvrQuestioner}. The enricher's hard-coded output directory
 *       {@code build/enriched-src} (relative to the test working directory, i.e. the module
 *       directory, which is git-ignored) is deleted before and after every test, so the
 *       tests are order-independent and leave no files behind.</li>
 * </ul>
 *
 * <p>Intentionally not covered (dead code, unreachable without changing production code):
 * the {@code type == null} / {@code className == null} guards (unreachable right after the
 * {@code instanceof} checks), the {@code methodStr.contains("{")} branch of
 * {@code asMethodSignature} (JavaParser 3.25.10's {@code getDeclarationAsString} never
 * includes the method body), and the {@code catch (IOException)} of {@code sanatize}
 * (a {@code BufferedReader} over a {@code StringReader} never throws).
 */
class JavaDocEnricherTest {

    private final PxLogService logService = mock(PxLogService.class);
    private final GldRtrvrQuestioner questioner = mock(GldRtrvrQuestioner.class);
    private final PxChunkDaoProvider chunkDaoProvider = mock(PxChunkDaoProvider.class);
    private final ApplicationEventPublisher eventPublisher = mock(ApplicationEventPublisher.class);
    private final PrjXPConfig cfg = new PrjXPConfig();

    private final JavaDocEnricher enricher = new JavaDocEnricher(
            logService, questioner, chunkDaoProvider, eventPublisher, cfg);

    /** Hard-coded output base of the enricher, relative to the test working directory (module dir). */
    private static final Path ENRICHED_SRC = Path.of("build", "enriched-src");

    @BeforeEach
    void cleanEnrichedSrc() throws IOException {
        deleteRecursively(ENRICHED_SRC);
    }

    @AfterEach
    void cleanUpEnrichedSrc() throws IOException {
        deleteRecursively(ENRICHED_SRC);
    }

    // ------------------------------------------------------------------
    // toPxChunkID: pure AST logic, no mocks needed for the logic itself
    // ------------------------------------------------------------------

    @Test
    void toPxChunkID_normalMethod() {
        MethodDeclaration method = firstMethod("package de.pkg;\nclass Foo { void bar() {} }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.Foo.void bar()");
    }

    @Test
    void toPxChunkID_methodWithParameters_omitsParameterNames() {
        MethodDeclaration method = firstMethod(
                "package de.pkg;\nclass Foo { int add(int a, int b) { return a + b; } }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.Foo.int add(int, int)");
    }

    @Test
    void toPxChunkID_varargs() {
        MethodDeclaration method = firstMethod("package de.pkg;\nclass Foo { void f(String... args) {} }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.Foo.void f(String...)");
    }

    @Test
    void toPxChunkID_genericReturnTypeAndParameters() {
        MethodDeclaration method = firstMethod(
                "package de.pkg;\nimport java.util.List;\nimport java.util.Map;" +
                        "\nclass Foo { Map<String, Integer> getMap(List<String> keys) { return null; } }");
        assertThat(enricher.toPxChunkID(method))
                .isEqualTo("de.pkg.Foo.Map<String, Integer> getMap(List<String>)");
    }

    @Test
    void toPxChunkID_throwsClauseExcluded() {
        MethodDeclaration method = firstMethod(
                "package de.pkg;\nimport java.io.IOException;\nclass Foo { void f() throws IOException {} }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.Foo.void f()");
    }

    @Test
    void toPxChunkID_methodNamedLikeConstructor() {
        // A real constructor is a ConstructorDeclaration, not a MethodDeclaration, so it can
        // never reach toPxChunkID (the enrich flow only iterates findAll(MethodDeclaration.class)).
        // This is the closest AST-valid analogue: a method whose name equals the class name.
        MethodDeclaration method = firstMethod("package de.pkg;\nclass Foo { void Foo() {} }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.Foo.void Foo()");
    }

    @Test
    void toPxChunkID_interfaceMethod() {
        MethodDeclaration method = firstMethod("package de.pkg;\ninterface I { void f(); }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.I.void f()");
    }

    @Test
    void toPxChunkID_staticFinalModifiersExcluded() {
        MethodDeclaration method = firstMethod("package de.pkg;\nclass Foo { public static final void f() {} }");
        assertThat(enricher.toPxChunkID(method)).isEqualTo("de.pkg.Foo.void f()");
    }

    @Test
    void toPxChunkID_methodInAnonymousClass_unsupportedType_returnsEmpty() {
        // The ObjectCreationExpr branch swaps the parent for the (non-TypeDeclaration) type,
        // which then fails the TypeDeclaration check and yields an empty ID.
        MethodDeclaration method = firstMethod(
                "package de.pkg;\nclass Foo { Object o = new Object() { void f() {} }; }");
        assertThat(enricher.toPxChunkID(method)).isEmpty();
    }

    @Test
    void toPxChunkID_unsupportedParent_returnsEmpty() {
        MethodDeclaration method = new MethodDeclaration(new NodeList<>(), new VoidType(), "f");
        method.setParentNode(new FieldDeclaration(new NodeList<>(),
                new VariableDeclarator(new ClassOrInterfaceType("String"), "x")));
        assertThat(enricher.toPxChunkID(method)).isEmpty();
    }

    // ------------------------------------------------------------------
    // enrichProject(Path)
    // ------------------------------------------------------------------

    @Test
    void enrichProject_allMethodsDocumented_noLlmNoWrite(@TempDir Path tempDir) throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Docd.java",
                "package de.pkg;\nclass Docd {\n" +
                        "    /** Does a. */\n    void a() {}\n" +
                        "    /** Does b. */\n    void b() {}\n}\n");

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        verifyNoInteractions(questioner, chunkDaoProvider, eventPublisher);
        assertThat(Files.exists(expectedTargetPath(file))).isFalse();
    }

    @Test
    void enrichProject_emptyDirectory_noInteraction(@TempDir Path tempDir) {
        assertThatCode(() -> enricher.enrichProject(tempDir)).doesNotThrowAnyException();
        verifyNoInteractions(questioner, chunkDaoProvider, eventPublisher);
    }

    @Test
    void enrichProject_undocumentedMethod_llmGeneratesJavadoc_publishesEventAndWritesFile(
            @TempDir Path tempDir) throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void bar() {}\n}\n");

        PxChunkDao dao = mock(PxChunkDao.class);
        when(dao.findById(anyString())).thenReturn(List.of());
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.of(dao));
        when(chunkDaoProvider.getModelName("default")).thenReturn("test-model");
        when(questioner.ask(anyString(), anyList(), any(Function.class)))
                .thenReturn("Hier ist das JavaDoc:\n/**\n * Does something useful.\n */\n");

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        ArgumentCaptor<JavaDocGeneratedEvent> captor = ArgumentCaptor.forClass(JavaDocGeneratedEvent.class);
        verify(eventPublisher).publishEvent(captor.capture());
        assertThat(captor.getValue().pxChunkID()).isEqualTo("de.pkg.Foo.void bar()");
        assertThat(captor.getValue().javadoc()).contains("Does something useful");

        // The context validator passed to the LLM accepts contexts mentioning the class
        // or the method, and rejects unrelated contexts.
        ArgumentCaptor<Function<String, Boolean>> validatorCaptor = ArgumentCaptor.captor();
        verify(questioner).ask(anyString(), anyList(), validatorCaptor.capture());
        Function<String, Boolean> validator = validatorCaptor.getValue();
        assertThat(validator.apply("de.pkg.Foo")).isTrue();
        assertThat(validator.apply("void bar()")).isTrue();
        assertThat(validator.apply("irrelevant context")).isFalse();

        Path target = expectedTargetPath(file);
        assertThat(Files.exists(target)).isTrue();
        assertThat(Files.readString(target)).contains("Does something useful");
    }

    @Test
    void enrichProject_llmReturnsNoJavadoc_warnsAndSkipsWrite(@TempDir Path tempDir) throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void bar() {}\n}\n");

        PxChunkDao dao = mock(PxChunkDao.class);
        when(dao.findById(anyString())).thenReturn(List.of());
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.of(dao));
        when(questioner.ask(anyString(), anyList(), any(Function.class)))
                .thenReturn("Das ist leider kein JavaDoc.");

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        verify(questioner).ask(anyString(), anyList(), any(Function.class));
        verifyNoInteractions(eventPublisher);
        assertThat(Files.exists(expectedTargetPath(file))).isFalse();
    }

    @Test
    void enrichProject_methodInAnonymousClass_unsupportedParent_warnsAndSkips(@TempDir Path tempDir)
            throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n" +
                        "    Object o = new Object() {\n        void f() {}\n    };\n" +
                        "    /** doc */\n    void g() {}\n}\n");

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        // The anonymous-class method is unsupported (log.severe) and yields no javadoc,
        // so no LLM call, no event, no write.
        verifyNoInteractions(questioner, chunkDaoProvider, eventPublisher);
        assertThat(Files.exists(expectedTargetPath(file))).isFalse();
    }

    @Test
    void enrichProject_targetAlreadyExists_skipsEnrichment(@TempDir Path tempDir) throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void bar() {}\n}\n");
        Path target = expectedTargetPath(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, "/* already enriched */");

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        verifyNoInteractions(questioner, chunkDaoProvider, eventPublisher);
        assertThat(Files.readString(target)).isEqualTo("/* already enriched */");
    }

    @Test
    void enrichProject_chunkDaoMissing_exceptionCaughtAndLogged(@TempDir Path tempDir) throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void bar() {}\n}\n");
        // chunkDaoProvider.get(...) -> Optional.empty() -> .get() throws NoSuchElementException
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.empty());

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        verify(logService).error(any(Throwable.class), anyString(), any(), any());
        verifyNoInteractions(questioner, eventPublisher);
        assertThat(Files.exists(expectedTargetPath(file))).isFalse();
    }

    @Test
    void enrichProject_writeFails_errorLogged(@TempDir Path tempDir) throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void bar() {}\n}\n");
        // Block the target's parent directory by creating it as a regular file:
        // Files.createDirectories then throws FileAlreadyExistsException (an IOException).
        Path target = expectedTargetPath(file);
        Files.createDirectories(target.getParent().getParent());
        Files.writeString(target.getParent(), "blocker");

        PxChunkDao dao = mock(PxChunkDao.class);
        when(dao.findById(anyString())).thenReturn(List.of());
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.of(dao));
        when(chunkDaoProvider.getModelName("default")).thenReturn("test-model");
        when(questioner.ask(anyString(), anyList(), any(Function.class)))
                .thenReturn("/**\n * Does something.\n */");

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();

        // The javadoc was generated and the event published ...
        verify(eventPublisher).publishEvent(any(JavaDocGeneratedEvent.class));
        // ... but the write failed and was logged.
        verify(logService).error(any(Throwable.class), anyString(), any());
        // The blocker file (the target's parent) is untouched, no target file was created.
        assertThat(Files.readString(target.getParent())).isEqualTo("blocker");
        assertThat(Files.exists(target)).isFalse();
    }

    @Test
    void enrichProject_multipleUndocumentedMethods_waitsMinWaitBetweenLlmCalls(@TempDir Path tempDir)
            throws IOException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void a() {}\n    void b() {}\n}\n");

        PxChunkDao dao = mock(PxChunkDao.class);
        when(dao.findById(anyString())).thenReturn(List.of());
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.of(dao));
        when(chunkDaoProvider.getModelName("default")).thenReturn("test-model");
        when(questioner.ask(anyString(), anyList(), any(Function.class)))
                .thenReturn("/**\n * Doc.\n */");

        long startNanos = System.nanoTime();
        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();
        long elapsedMs = (System.nanoTime() - startNanos) / 1_000_000;

        // The first LLM call needs no wait (the rate-limit timestamp starts at 0),
        // the second one sleeps for (almost) the full MIN_WAIT.
        assertThat(elapsedMs).isGreaterThanOrEqualTo(JavaDocEnricher.MIN_WAIT - 500);
        verify(questioner, times(2)).ask(anyString(), anyList(), any(Function.class));
        verify(eventPublisher, times(2)).publishEvent(any(JavaDocGeneratedEvent.class));
    }

    @Test
    void enrichProject_interruptedSleep_isSwallowedAndProcessingContinues(@TempDir Path tempDir)
            throws IOException, InterruptedException {
        Path file = writeSourceFile(tempDir, "src/main/java/de/pkg/Foo.java",
                "package de.pkg;\nclass Foo {\n    void a() {}\n    void b() {}\n}\n");

        PxChunkDao dao = mock(PxChunkDao.class);
        when(dao.findById(anyString())).thenReturn(List.of());
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.of(dao));
        when(chunkDaoProvider.getModelName("default")).thenReturn("test-model");
        when(questioner.ask(anyString(), anyList(), any(Function.class)))
                .thenReturn("/**\n * Doc.\n */");

        // Interrupt the test thread after 1s: the enricher's MIN_WAIT sleep (started right
        // after the first LLM call, lasting ~5s) then throws InterruptedException, which
        // the enricher swallows and continues with the second method.
        Thread self = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException ignored) {
                // the interrupter itself may be interrupted; still interrupt the test thread
            }
            self.interrupt();
        });
        interrupter.start();

        assertThatCode(() -> enricher.enrichProject(tempDir.resolve("src/main/java")))
                .doesNotThrowAnyException();
        // Clear a (theoretically) leftover interrupt flag so the join below cannot throw.
        Thread.interrupted();
        interrupter.join(5000);

        verify(questioner, times(2)).ask(anyString(), anyList(), any(Function.class));
        verify(eventPublisher, times(2)).publishEvent(any(JavaDocGeneratedEvent.class));
    }

    // ------------------------------------------------------------------
    // enrichProject(Path[])
    // ------------------------------------------------------------------

    @Test
    void enrichProject_paths_ioExceptionIsCaughtPerPath_remainingPathsContinue(@TempDir Path tempDir)
            throws IOException {
        // A source tree whose "java file" is a broken symlink: SourceRoot accepts the
        // directory, but reading the file fails with NoSuchFileException (an IOException),
        // so enrichProject(Path) throws. (A non-existent root would throw
        // IllegalArgumentException instead, which the Path[] loop does NOT catch.)
        Path badRoot = tempDir.resolve("bad/src/main/java");
        Files.createDirectories(badRoot.resolve("de/pkg"));
        Files.createSymbolicLink(badRoot.resolve("de/pkg/Broken.java"),
                tempDir.resolve("no-such-file.java"));

        Path goodRoot = tempDir.resolve("good/src/main/java");
        writeSourceFile(tempDir, "good/src/main/java/de/pkg/Good.java",
                "package de.pkg;\nclass Good {\n    void a() {}\n}\n");

        PxChunkDao dao = mock(PxChunkDao.class);
        when(dao.findById(anyString())).thenReturn(List.of());
        when(chunkDaoProvider.get("cwd")).thenReturn(Optional.of(dao));
        when(chunkDaoProvider.getModelName("default")).thenReturn("test-model");
        when(questioner.ask(anyString(), anyList(), any(Function.class)))
                .thenReturn("/**\n * ok\n */");

        assertThatCode(() -> enricher.enrichProject(new Path[]{badRoot, goodRoot}))
                .doesNotThrowAnyException();

        // The bad path is logged, not fatal ...
        verify(logService).error(any(Throwable.class), anyString(), any(), any());
        // ... and the good path is still enriched (LLM asked, event published).
        verify(questioner).ask(anyString(), anyList(), any(Function.class));
        verify(eventPublisher).publishEvent(any(JavaDocGeneratedEvent.class));
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private static MethodDeclaration firstMethod(String source) {
        return StaticJavaParser.parse(source).findAll(MethodDeclaration.class).get(0);
    }

    private static Path writeSourceFile(Path tempDir, String relativePath, String content) throws IOException {
        Path file = tempDir.resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
        return file;
    }

    /**
     * Mirrors the target path computation in {@code JavaDocEnricher.enrichProject(Path)}:
     * {@code build/enriched-src} + the source path from the first "src" segment on
     * (or just the file name if the path contains no "src").
     */
    private static Path expectedTargetPath(Path sourceFile) {
        String pathStr = sourceFile.toString();
        int srcIndex = pathStr.indexOf("src");
        String relativePath = (srcIndex != -1) ? pathStr.substring(srcIndex) : sourceFile.getFileName().toString();
        return ENRICHED_SRC.resolve(relativePath);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    throw new RuntimeException("Cannot delete " + p, e);
                }
            });
        }
    }
}
