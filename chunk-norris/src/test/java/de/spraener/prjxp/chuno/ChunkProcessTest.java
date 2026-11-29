package de.spraener.prjxp.chuno;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.json.JsonMapper;
import de.spraener.prjxp.chuno.code.CodeGraphCoordinator;
import de.spraener.prjxp.chuno.veto.VetoRegistry;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.errorlog.PxLogService;
import de.spraener.prjxp.common.graph.CodeGraphIo;
import de.spraener.prjxp.common.language.CodeGraphBuilder;
import de.spraener.prjxp.common.language.LanguagePack;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.language.LeidenWeighter;
import de.spraener.prjxp.common.model.CodeGraph;
import de.spraener.prjxp.common.model.EdgeType;
import de.spraener.prjxp.common.model.GraphEdge;
import de.spraener.prjxp.common.model.GraphNode;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.transfer.TransferCrypto;
import de.spraener.prjxp.common.transfer.TransferEncryptMode;
import de.spraener.prjxp.common.transfer.TransferPasswordResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.AbstractEnvironment;
import org.springframework.core.env.MapPropertySource;
import org.springframework.test.util.ReflectionTestUtils;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChunkProcessTest {
    @TempDir
    Path tempDir;

    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream capturedOut;

    @BeforeEach
    void captureConsole() {
        capturedOut = new ByteArrayOutputStream();
        System.setOut(new PrintStream(capturedOut, true));
    }

    @AfterEach
    void restoreConsole() {
        System.setOut(originalOut);
    }

    private PrjXPConfig configWith(String passwordEnvKey) throws Exception {
        return configWith(passwordEnvKey, tempDir.resolve("out.jsonl").toString());
    }

    private PrjXPConfig configWith(String passwordEnvKey, String jsonlFile) throws Exception {
        Path rootDir = tempDir.resolve("src");
        Files.createDirectories(rootDir);
        Files.writeString(rootDir.resolve("src.txt"), "some source text");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("cwd");
        pd.setRootDir(rootDir.toString());
        pd.setJsonlFile(jsonlFile);

        PrjXPConfig cfg = new PrjXPConfig();
        cfg.setActiveProject("cwd");
        cfg.getProjects().add(pd);
        cfg.getTransfer().setPasswordEnv(passwordEnvKey);
        return cfg;
    }

    private ChunkProcess uut(PrjXPConfig cfg, String passwordValue) {
        return uut(cfg, passwordValue, stubFactory(), emptyRegistry());
    }

    private ChunkProcess uut(PrjXPConfig cfg, String passwordValue, ChunkerFactory factory) {
        return uut(cfg, passwordValue, factory, emptyRegistry());
    }

    private ChunkProcess uut(PrjXPConfig cfg, String passwordValue, ChunkerFactory factory, LanguagePackRegistry registry) {
        return new ChunkProcess(
                Mockito.mock(PxLogService.class),
                factory,
                Mockito.mock(ApplicationEventPublisher.class),
                noVeto(),
                cfg,
                resolverWith(cfg.getTransfer().getPasswordEnv(), passwordValue),
                new CodeGraphCoordinator(registry, noVeto(), new LeidenWeighter())
        );
    }

    private LanguagePackRegistry emptyRegistry() {
        return new LanguagePackRegistry(List.of(), List.of());
    }

    /** A registry whose single pack exposes the given weighted graph. */
    private LanguagePackRegistry registryWith(CodeGraph graph) {
        LanguagePack fakePack = new LanguagePack() {
            @Override public String language() { return "java"; }
            @Override public String mimeType() { return "text/x-java-code"; }
            @Override public Optional<CodeGraphBuilder> codeGraph() {
                CodeGraphBuilder builder = new CodeGraphBuilder() {
                    @Override public boolean matches(File f) { return false; }
                    @Override public void beginRun() {}
                    @Override public void process(File f) {}
                    @Override public CodeGraph build() { return graph; }
                    @Override public Optional<CodeGraph> weightedGraph() { return Optional.of(graph); }
                };
                return Optional.of(builder);
            }
        };
        return new LanguagePackRegistry(List.of(fakePack), List.of());
    }

    private String decryptedOutput(PrjXPConfig cfg, char[] password) throws Exception {
        byte[] bytes = Files.readAllBytes(Path.of(cfg.getActiveProject().orElseThrow().getJsonlFile()));
        try (InputStream in = TransferCrypto.openDecryptedInputStream(new ByteArrayInputStream(bytes), password)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void execute_withoutPassword_writesPlaintextJsonl() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");

        uut(cfg, null).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).doesNotStartWith("PRJXPENC");
        assertThat(content).contains("\"content\":\"hello world content\"");
    }

    @Test
    void execute_withEnvPassword_writesEncryptedFile() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_PASSWORD_XYZ");

        uut(cfg, "env-pw").execute();

        byte[] bytes = Files.readAllBytes(tempDir.resolve("out.jsonl"));
        assertThat(new String(bytes, 0, 8, StandardCharsets.US_ASCII)).isEqualTo("PRJXPENC");

        String decrypted = decryptedOutput(cfg, "env-pw".toCharArray());
        assertThat(decrypted).contains("\"content\":\"hello world content\"");
    }

    @Test
    void execute_withForceEncryptAndNoPassword_generatesAndRepeatsBanner() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        cfg.getTransfer().setEncrypt(TransferEncryptMode.TRUE);

        uut(cfg, null).execute();

        String console = capturedOut.toString();
        assertThat(console).contains("[SECURITY] Generated transfer password:");
        assertThat(console).contains("[SECURITY] REPEAT transfer password:");

        String generated = console.lines()
                .dropWhile(line -> !line.equals("[SECURITY] Generated transfer password:"))
                .skip(1)
                .findFirst()
                .orElseThrow();
        assertThat(generated).isNotBlank();

        byte[] bytes = Files.readAllBytes(tempDir.resolve("out.jsonl"));
        assertThat(new String(bytes, 0, 8, StandardCharsets.US_ASCII)).isEqualTo("PRJXPENC");
        String decrypted = decryptedOutput(cfg, generated.toCharArray());
        assertThat(decrypted).contains("\"content\":\"hello world content\"");
    }

    @Test
    void execute_withNoEncryptAndEnvPassword_writesPlaintext() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_PASSWORD_XYZ");
        cfg.getTransfer().setEncrypt(TransferEncryptMode.FALSE);

        uut(cfg, "env-pw").execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).doesNotStartWith("PRJXPENC");
        assertThat(content).contains("\"content\":\"hello world content\"");
    }

    // ------------------------------------------------------------------ JSONL output dir creation (Phase 08)

    @Test
    void execute_withMissingParentDir_createsDirAndWritesFile() throws Exception {
        Path jsonlFile = tempDir.resolve("nested/deep/out.jsonl");   // parent dirs do NOT exist
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ", jsonlFile.toString());

        uut(cfg, null).execute();

        assertThat(jsonlFile).exists();
        assertThat(Files.readString(jsonlFile)).contains("\"content\":\"hello world content\"");
        assertThat(capturedOut.toString()).isEmpty();   // no JSONL leak to stdout
    }

    @Test
    void execute_withParentIsAFile_fallsBackToStdout() throws Exception {
        Path blocker = tempDir.resolve("blocker");
        Files.writeString(blocker, "i am a file, not a directory");
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ", blocker.resolve("out.jsonl").toString());

        uut(cfg, null).execute();

        // createDirectories(parent) throws FileAlreadyExistsException (parent is a regular file) -> stdout fallback.
        // Assert via Files.exists (NOT doesNotExist): Files.notExists cannot resolve a path whose parent is a
        // regular file (ENOTDIR) and would falsely report "exists".
        assertThat(Files.exists(blocker.resolve("out.jsonl"))).isFalse();
        assertThat(capturedOut.toString()).contains("\"content\":\"hello world content\"");   // stdout fallback preserved
    }

    // ------------------------------------------------------------------ graph artifact (Phase 02)

    private CodeGraph sampleGraph() {
        return new CodeGraph(
                List.of(GraphNode.type("demo.Sample", "src/Sample.java", "java")),
                List.of(new GraphEdge("demo.Sample", "demo.Base", EdgeType.EXTENDS, true))
        );
    }

    @Test
    void execute_withoutPassword_writesPlainGraphArtifact() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");

        uut(cfg, null, stubFactory(), registryWith(sampleGraph())).execute();

        Path graphFile = tempDir.resolve("out.graph.json");
        assertThat(graphFile).exists();
        CodeGraph read = new CodeGraphIo().read(graphFile);
        assertThat(read.nodes()).extracting(GraphNode::id).contains("demo.Sample");
        assertThat(read.edges()).extracting(GraphEdge::target).contains("demo.Base");
    }

    @Test
    void execute_withPassword_writesEncryptedGraphArtifact() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_PASSWORD_XYZ");

        uut(cfg, "env-pw", stubFactory(), registryWith(sampleGraph())).execute();

        byte[] bytes = Files.readAllBytes(tempDir.resolve("out.graph.json"));
        assertThat(new String(bytes, 0, 8, StandardCharsets.US_ASCII)).isEqualTo("PRJXPENC");
        try (InputStream in = TransferCrypto.openAuto(new ByteArrayInputStream(bytes), "env-pw".toCharArray())) {
            CodeGraph read = new CodeGraphIo().read(in);
            assertThat(read.nodes()).extracting(GraphNode::id).contains("demo.Sample");
            assertThat(read.edges()).extracting(GraphEdge::target).contains("demo.Base");
        }
    }

    @Test
    void postWalkChunks_getLeidenMetadataFromParentTypeNode() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        // No pre-set rating: the CodeGraphCoordinator applies the LeidenWeighter, which computes
        // clusterId "c0" (single node) and weight 0.0 (degree centrality of an edge-less node).
        CodeGraph graph = new CodeGraph(
                List.of(GraphNode.type("demo.Sample", "src/Sample.java", "java")),
                List.of()
        );
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class))).thenReturn(Stream.empty());
        Mockito.when(factory.listPostWalkChunker()).thenAnswer(inv -> Stream.of(postWalkChunker("demo.Sample")));
        uut(cfg, null, factory, registryWith(graph)).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"leiden_cluster_id\":\"c0\"");
        assertThat(content).contains("\"leiden_weight\":\"0.0\"");
    }

    @Test
    void postWalkMethodNodesDoNotGetLeidenMetadata() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        CodeGraph graph = new CodeGraph(
                List.of(GraphNode.method("demo.Sample#add(int,int)", "src/Sample.java", "java").withRating("c0", 0.5)),
                List.of()
        );
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class))).thenReturn(Stream.empty());
        Mockito.when(factory.listPostWalkChunker()).thenAnswer(inv -> Stream.of(postWalkChunker("demo.Sample#add(int,int)")));
        uut(cfg, null, factory, registryWith(graph)).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).doesNotContain("leiden_cluster_id");
        assertThat(content).doesNotContain("leiden_weight");
    }

    private PxChunker postWalkChunker(String parent) {
        return new PxChunker() {
            @Override
            public Stream<PxChunk> chunk(File f) {
                return Stream.of(PxChunk.create(c -> {
                    c.setId(parent + ".dependencies");
                    c.setParent(parent);
                    c.setMimeType("text/plain");
                    c.setContent("deps");
                }));
            }

            @Override
            public boolean matches(File f) {
                return false;
            }
        };
    }

    private ChunkerFactory stubFactory() {
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class)))
                .thenAnswer(invocation -> Stream.of(stubChunker()));
        Mockito.when(factory.listPostWalkChunker()).thenReturn(Stream.empty());
        return factory;
    }

    private PxChunker stubChunker() {
        return new PxChunker() {
            @Override
            public Stream<PxChunk> chunk(File f) {
                return Stream.of(PxChunk.create(c -> {
                    c.setId("chunk-1");
                    c.setMimeType("text/plain");
                    c.setFile(f.getAbsolutePath());
                    c.setContent("hello world content");
                }));
            }

            @Override
            public boolean matches(File f) {
                return true;
            }
        };
    }

    private ChunkerFactory factoryWithFullTextChunker() {
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class)))
                .thenAnswer(invocation -> Stream.of(stubChunker(), new FullTextChunker()));
        Mockito.when(factory.listPostWalkChunker()).thenReturn(Stream.empty());
        return factory;
    }

    // ------------------------------------------------------------------ fulltext gating

    @Test
    void fulltextDisabledFiltersFullTextChunker() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");

        uut(cfg, null, factoryWithFullTextChunker()).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"content\":\"hello world content\"");
        assertThat(content).doesNotContain("FULLTEXT");
    }

    @Test
    void fulltextEnabledIncludesFullTextChunker() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        cfg.getActiveProject().orElseThrow().setFulltext(true);

        uut(cfg, null, factoryWithFullTextChunker()).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"content\":\"hello world content\"");
        assertThat(content).contains("FULLTEXT");
        assertThat(content).contains("some source text");
    }

    // ------------------------------------------------------------------ ID collision (basename vs. path)

    @Test
    void sameBasenameFilesInDifferentDirs_getUniquePathBasedIds() throws Exception {
        Path rootDir = tempDir.resolve("src");
        Files.createDirectories(rootDir.resolve("dir1"));
        Files.createDirectories(rootDir.resolve("dir2"));
        Files.writeString(rootDir.resolve("dir1/README.md"), "# one");
        Files.writeString(rootDir.resolve("dir2/README.md"), "# two");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("cwd");
        pd.setRootDir(rootDir.toString());
        pd.setJsonlFile(tempDir.resolve("out.jsonl").toString());

        PrjXPConfig cfg = new PrjXPConfig();
        cfg.setActiveProject("cwd");
        cfg.getProjects().add(pd);
        cfg.getTransfer().setPasswordEnv("PRJXP_TEST_NO_PASSWORD_XYZ");

        // A chunker that sets the ID to the file's basename (like MarkdownChunker) — the collision case
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class)))
                .thenAnswer(inv -> {
                    File f = inv.getArgument(0);
                    return Stream.of(new PxChunker() {
                        @Override
                        public Stream<PxChunk> chunk(File file) {
                            return Stream.of(PxChunk.create(c -> {
                                c.setId(file.getName());   // basename-based (the bug)
                                c.setMimeType("text/markdown");
                                c.setFile(file.getAbsolutePath());
                                c.setContent("content of " + file.getName());
                            }));
                        }

                        @Override
                        public boolean matches(File file) {
                            return true;
                        }
                    });
                });
        Mockito.when(factory.listPostWalkChunker()).thenReturn(Stream.empty());

        uut(cfg, null, factory).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        // The IDs must be path-based (unique per directory), not both "README.md"
        assertThat(content).contains("\"id\":\"dir1/README.md\"");
        assertThat(content).contains("\"id\":\"dir2/README.md\"");
        // And the colliding basename ID must NOT appear
        assertThat(content).doesNotContain("\"id\":\"README.md\"");
    }

    @Test
    void nonBasenameIdsAreLeftUntouched() throws Exception {
        // FQN-style IDs (Java/TS chunkers) must not be mangled by the rebasing
        Path rootDir = tempDir.resolve("src");
        Files.createDirectories(rootDir);
        Files.writeString(rootDir.resolve("Foo.java"), "class Foo {}");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("cwd");
        pd.setRootDir(rootDir.toString());
        pd.setJsonlFile(tempDir.resolve("out.jsonl").toString());

        PrjXPConfig cfg = new PrjXPConfig();
        cfg.setActiveProject("cwd");
        cfg.getProjects().add(pd);
        cfg.getTransfer().setPasswordEnv("PRJXP_TEST_NO_PASSWORD_XYZ");

        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class)))
                .thenAnswer(inv -> Stream.of(new PxChunker() {
                    @Override
                    public Stream<PxChunk> chunk(File file) {
                        return Stream.of(PxChunk.create(c -> {
                            c.setId("com.example.Foo");   // FQN-based, not basename-based
                            c.setMimeType("text/x-java");
                            c.setFile(file.getAbsolutePath());
                            c.setContent("class Foo {}");
                        }));
                    }

                    @Override
                    public boolean matches(File file) {
                        return true;
                    }
                }));
        Mockito.when(factory.listPostWalkChunker()).thenReturn(Stream.empty());

        uut(cfg, null, factory).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"id\":\"com.example.Foo\"");
    }

    // ------------------------------------------------------------------ error paths

    @Test
    void execute_withoutActiveProject_throwsIllegalStateException() {
        PrjXPConfig cfg = new PrjXPConfig();
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("cwd");
        cfg.getProjects().add(pd);
        cfg.setActiveProject("missing");
        cfg.getTransfer().setPasswordEnv("PRJXP_TEST_NO_PASSWORD_XYZ");

        assertThatThrownBy(() -> uut(cfg, null).execute())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing");
    }

    @Test
    void execute_withJsonlTargetBeingADirectory_fallsBackToStdout() throws Exception {
        // FileOutputStream on a directory throws FileNotFoundException -> stdout fallback
        Path dir = tempDir.resolve("outdir");
        Files.createDirectories(dir);
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ", dir.toString());

        uut(cfg, null).execute();

        assertThat(capturedOut.toString()).contains("\"content\":\"hello world content\"");
    }

    @Test
    void execute_withChunkWithoutFile_keepsNullFileAndSkipsRebase() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class))).thenAnswer(inv -> Stream.of(new PxChunker() {
            @Override
            public Stream<PxChunk> chunk(File f) {
                return Stream.of(PxChunk.create(c -> {
                    c.setId("README.md:1");   // basename-based id
                    c.setMimeType("text/plain");
                    // deliberately no file -> null
                    c.setContent("content without file");
                }));
            }

            @Override
            public boolean matches(File f) {
                return true;
            }
        }));
        Mockito.when(factory.listPostWalkChunker()).thenReturn(Stream.empty());

        uut(cfg, null, factory).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"content\":\"content without file\"");
        // null file -> null relPath -> the id must NOT have been rebased
        assertThat(content).contains("\"id\":\"README.md:1\"");
    }

    @Test
    void execute_withUnwritableGraphTarget_swallowsTheArtifactError() throws Exception {
        Path blocker = tempDir.resolve("blocker");
        Files.writeString(blocker, "i am a file, not a directory");
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        cfg.getActiveProject().orElseThrow().setGraphFile(blocker.resolve("out.graph.json").toString());

        uut(cfg, null, stubFactory(), registryWith(sampleGraph())).execute();

        // the run must complete despite the artifact failure
        assertThat(Files.readString(tempDir.resolve("out.jsonl"))).contains("\"content\":\"hello world content\"");
    }

    @Test
    void checkVetosSingleArgDelegatesToTheVetoRegistry() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        Path vetoed = tempDir.resolve("vetoed.txt");
        VetoRegistry vetos = Mockito.mock(VetoRegistry.class);
        Mockito.when(vetos.shouldVeto(Mockito.any(Path.class))).thenReturn(false);
        Mockito.when(vetos.shouldVeto(vetoed)).thenReturn(true);   // more specific, declared last -> wins

        ChunkProcess p = new ChunkProcess(
                Mockito.mock(PxLogService.class), stubFactory(),
                Mockito.mock(ApplicationEventPublisher.class), vetos,
                cfg, resolverWith("PRJXP_TEST_NO_PASSWORD_XYZ", null),
                new CodeGraphCoordinator(emptyRegistry(), noVeto(), new LeidenWeighter()));

        assertThat(p.checkVetos(vetoed)).isFalse();
        assertThat(p.checkVetos(tempDir.resolve("other.txt"))).isTrue();
    }

    @Test
    void toJSONL_withFailingMapper_returnsEmptyString() throws Exception {
        PrjXPConfig cfg = configWith("PRJXP_TEST_NO_PASSWORD_XYZ");
        ChunkProcess p = uut(cfg, null);
        JsonMapper badMapper = Mockito.mock(JsonMapper.class);
        Mockito.when(badMapper.writeValueAsString(Mockito.any())).thenThrow(new JsonProcessingException(new RuntimeException("boom")) {
        });
        ReflectionTestUtils.setField(p, "jsonMapper", badMapper);

        PxChunk chunk = PxChunk.create(c -> c.setId("x"));
        assertThat(p.toJSONL(chunk)).isEmpty();
    }

    private VetoRegistry noVeto() {
        VetoRegistry vetos = Mockito.mock(VetoRegistry.class);
        Mockito.when(vetos.shouldVeto(Mockito.any(Path.class))).thenReturn(false);
        Mockito.when(vetos.shouldVeto(Mockito.any(Path.class), Mockito.any(de.spraener.prjxp.common.config.ProjectDefinition.class))).thenReturn(false);
        return vetos;
    }

    private TransferPasswordResolver resolverWith(String key, String value) {
        AbstractEnvironment env = new AbstractEnvironment() {
        };
        Map<String, Object> props = new HashMap<>();
        if (value != null) {
            props.put(key, value);
        }
        env.getPropertySources().addFirst(new MapPropertySource("test", props));
        return new TransferPasswordResolver(env);
    }
}
