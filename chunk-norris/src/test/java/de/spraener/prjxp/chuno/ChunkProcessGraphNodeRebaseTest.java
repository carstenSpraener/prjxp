package de.spraener.prjxp.chuno;

import de.spraener.prjxp.chuno.code.CodeGraphCoordinator;
import de.spraener.prjxp.chuno.veto.VetoRegistry;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.errorlog.PxLogService;
import de.spraener.prjxp.common.graph.GraphMetadata;
import de.spraener.prjxp.common.language.LanguagePackRegistry;
import de.spraener.prjxp.common.language.LeidenWeighter;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.model.PxChunker;
import de.spraener.prjxp.common.transfer.TransferPasswordResolver;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mockito;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.env.AbstractEnvironment;
import org.springframework.core.env.MapPropertySource;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Phase 01 (ID contract): the host must rebase the {@code graph_node} metadata with the same
 * rule as the chunk ID, so that for files without a {@code class_name} the chunk ID, the
 * {@code graph_node} metadata and the graph node ID all end up byte-identical
 * (project-relative path). Driven via the public {@code execute()} path with a temp project.
 */
class ChunkProcessGraphNodeRebaseTest {

    @TempDir
    Path tempDir;

    private PrjXPConfig cfgWith(Path rootDir) throws Exception {
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("cwd");
        pd.setRootDir(rootDir.toString());
        pd.setJsonlFile(tempDir.resolve("out.jsonl").toString());

        PrjXPConfig cfg = new PrjXPConfig();
        cfg.setActiveProject("cwd");
        cfg.getProjects().add(pd);
        cfg.getTransfer().setPasswordEnv("PRJXP_TEST_NO_PASSWORD_XYZ");
        return cfg;
    }

    private VetoRegistry noVeto() {
        VetoRegistry vetos = Mockito.mock(VetoRegistry.class);
        Mockito.when(vetos.shouldVeto(Mockito.any(Path.class))).thenReturn(false);
        Mockito.when(vetos.shouldVeto(Mockito.any(Path.class), Mockito.any(ProjectDefinition.class))).thenReturn(false);
        return vetos;
    }

    private TransferPasswordResolver noPasswordResolver() {
        AbstractEnvironment env = new AbstractEnvironment() {
        };
        env.getPropertySources().addFirst(new MapPropertySource("test", new HashMap<String, Object>()));
        return new TransferPasswordResolver(env);
    }

    private ChunkProcess uut(PrjXPConfig cfg, ChunkerFactory factory) {
        VetoRegistry vetos = noVeto();
        return new ChunkProcess(
                Mockito.mock(PxLogService.class),
                factory,
                Mockito.mock(ApplicationEventPublisher.class),
                vetos,
                cfg,
                noPasswordResolver(),
                new CodeGraphCoordinator(new LanguagePackRegistry(List.of(), List.of()), vetos, new LeidenWeighter()));
    }

    private ChunkerFactory factoryReturning(PxChunker chunker) {
        ChunkerFactory factory = Mockito.mock(ChunkerFactory.class);
        Mockito.when(factory.createChunker(Mockito.any(File.class))).thenAnswer(inv -> Stream.of(chunker));
        Mockito.when(factory.listPostWalkChunker()).thenReturn(Stream.empty());
        return factory;
    }

    /** A chunker emitting one chunk with the given id and (optionally) graph_node metadata. */
    private PxChunker chunker(String id, String graphNode) {
        return new PxChunker() {
            @Override
            public Stream<PxChunk> chunk(File f) {
                return Stream.of(PxChunk.create(c -> {
                    c.setId(id);
                    c.setMimeType("text/x-gdscript");
                    c.setFile(f.getAbsolutePath());
                    c.setContent("content of " + f.getName());
                    if (graphNode != null) {
                        c.getMetadata().put(GraphMetadata.GRAPH_NODE, graphNode);
                    }
                }));
            }

            @Override
            public boolean matches(File f) {
                return true;
            }
        };
    }

    @Test
    void basenameGraphNode_isRebasedWithTheChunkId() throws Exception {
        Path rootDir = tempDir.resolve("proj");
        Files.createDirectories(rootDir.resolve("src"));
        Files.writeString(rootDir.resolve("src/player.gd"), "class Player:\n\tpass\n");
        PrjXPConfig cfg = cfgWith(rootDir);

        uut(cfg, factoryReturning(chunker("player.gd", "player.gd"))).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"id\":\"src/player.gd\"");
        assertThat(content).contains("\"graph_node\":\"src/player.gd\"");
    }

    @Test
    void classNameBasedGraphNode_isLeftUntouched() throws Exception {
        Path rootDir = tempDir.resolve("proj");
        Files.createDirectories(rootDir.resolve("src"));
        Files.writeString(rootDir.resolve("src/player.gd"), "class_name Player\n\nfunc move(dir):\n\tpass\n");
        PrjXPConfig cfg = cfgWith(rootDir);

        uut(cfg, factoryReturning(chunker("Player", "Player.move(dir)"))).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"id\":\"Player\"");
        assertThat(content).contains("\"graph_node\":\"Player.move(dir)\"");
    }

    @Test
    void basenamePrefixedMethodGraphNode_isRebasedWithTheChunkId() throws Exception {
        // §5 byte-identity row: no class_name, method node -> "src/player.gd.move(dir)"
        Path rootDir = tempDir.resolve("proj");
        Files.createDirectories(rootDir.resolve("src"));
        Files.writeString(rootDir.resolve("src/player.gd"), "func move(dir):\n\tpass\n");
        PrjXPConfig cfg = cfgWith(rootDir);

        uut(cfg, factoryReturning(chunker("player.gd.move(dir)", "player.gd.move(dir)"))).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"id\":\"src/player.gd.move(dir)\"");
        assertThat(content).contains("\"graph_node\":\"src/player.gd.move(dir)\"");
    }

    @Test
    void missingGraphNodeMetadata_noException_idStillRebased() throws Exception {
        Path rootDir = tempDir.resolve("proj");
        Files.createDirectories(rootDir.resolve("src"));
        Files.writeString(rootDir.resolve("src/player.gd"), "pass\n");
        PrjXPConfig cfg = cfgWith(rootDir);

        uut(cfg, factoryReturning(chunker("player.gd", null))).execute();

        String content = Files.readString(tempDir.resolve("out.jsonl"));
        assertThat(content).contains("\"id\":\"src/player.gd\"");
        assertThat(content).doesNotContain("graph_node");
    }
}
