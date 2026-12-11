package de.spraener.prjxp.mcp.hub;

import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.embedding.EmbeddingModelFactory;
import de.spraener.prjxp.common.embedding.IndexMetaStore;
import de.spraener.prjxp.common.embedding.ProjectEmbeddingModelResolver;
import de.spraener.prjxp.common.model.IndexEmbeddingMeta;
import de.spraener.prjxp.common.store.PxChunkDaoProvider;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.mcp.EmbeddingMismatchException;
import de.spraener.prjxp.chuno.veto.VetoRegistry;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.model.output.Response;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * A project declares its own embedding model: ingest and query use it, a dimension that does not
 * fit the shared index is rejected, and a model drift between configuration and index blocks the
 * search with an actionable error instead of returning noise.
 */
class ProjectEmbeddingProfileTest {

    private static final int DIMENSION = 8;

    @TempDir
    Path tempDir;

    private LuceneEmbeddingStore luceneStore;
    private PxChunkDaoProvider daoProvider;
    private PrjXPConfig cfg;
    private HubProperties hub;
    private HubProjectRegistry registry;
    private final Map<String, EmbeddingModel> models = new HashMap<>();
    private EmbeddingModel globalModel;

    @BeforeEach
    void setUp() throws Exception {
        Path storeDir = Files.createDirectories(tempDir.resolve("store"));
        luceneStore = new LuceneEmbeddingStore(storeDir, DIMENSION);
        daoProvider = new PxChunkDaoProvider(List.of());

        hub = new HubProperties();
        hub.setProjectsRoot(Files.createDirectories(tempDir.resolve("projects")).toString());
        hub.setImportDir(Files.createDirectories(tempDir.resolve("import")).toString());
        hub.setLibrariesRoot(tempDir.resolve("libraries").toString());
        hub.setGithubRoot(tempDir.resolve("github").toString());

        cfg = new PrjXPConfig();
        cfg.getEmbedding().setType(PrjXPConfig.EmbeddingModelType.OPEN_AI);
        cfg.getEmbedding().setApiBaseURL("http://localhost:1234/v1");
        cfg.getEmbedding().setApiKey("test-key");
        cfg.getEmbedding().setModelName("global-model");
        cfg.getEmbedding().setTimeout(20);
        cfg.getEmbedding().setMaxSegmentsPerBatch(8);
        cfg.getEmbedding().setQueryPrompt("PREFIX: ");
        cfg.getEmbeddingStoreLucene().setIndexPath(storeDir.toString());
        cfg.getEmbeddingStoreLucene().setVectorDimension(DIMENSION);

        globalModel = model("global-model");
        registry = new HubProjectRegistry(cfg, hub, daoProvider, luceneStore, globalModel,
                new ProjectConfigFileParser(),
                new LiveUpdateScanner(hub, mock(VetoRegistry.class), luceneStore,
                        new com.fasterxml.jackson.databind.ObjectMapper()));

        EmbeddingModelFactory factory = mock(EmbeddingModelFactory.class);
        when(factory.create(any())).thenAnswer(inv -> {
            PrjXPConfig.EmbeddingConfig candidate = inv.getArgument(0);
            return models.computeIfAbsent(candidate.getModelName(), this::model);
        });
        registry.setEmbeddingResolver(new ProjectEmbeddingModelResolver(cfg, factory, globalModel));
    }

    @AfterEach
    void tearDown() {
        luceneStore.close();
    }

    private EmbeddingModel model(String name) {
        EmbeddingModel model = mock(EmbeddingModel.class);
        when(model.dimension()).thenReturn(DIMENSION);
        when(model.embed(anyString())).thenAnswer(inv -> Response.from(Embedding.from(new float[DIMENSION])));
        return model;
    }

    private Path projectDir(String name, String yaml) throws Exception {
        Path dir = Files.createDirectories(tempDir.resolve("projects").resolve(name));
        Files.writeString(dir.resolve("prjxp.yaml"), "name: " + name + "\n" + yaml);
        return dir;
    }

    @Test
    void queriesUseTheProjectModelAndItsQueryPrompt() throws Exception {
        registry.registerProject("math", projectDir("math",
                "embeddingModel: project-model\nembeddingQueryPrompt: \"\"\n"));
        EmbeddingModel projectModel = models.get("project-model");

        daoProvider.get("math").orElseThrow().searchVector("mean value", Map.of(), 5);

        verify(projectModel).embed("mean value");            // empty prompt -> no prefix
        verify(globalModel, never()).embed(anyString());
    }

    @Test
    void projectsWithoutAnOverrideKeepUsingTheGlobalModelAndPrompt() throws Exception {
        registry.registerProject("plain", projectDir("plain", ""));

        daoProvider.get("plain").orElseThrow().searchVector("query", Map.of(), 5);

        verify(globalModel).embed("PREFIX: query");
    }

    @Test
    void aDimensionThatDoesNotFitTheSharedIndexFailsTheProjectWithoutARegistration() throws Exception {
        registry.registerProject("wide", projectDir("wide",
                "embeddingModel: project-model\nembeddingDimension: 16\n"));

        ProjectEntry entry = registry.entry("wide").orElseThrow();
        assertThat(entry.getStatus()).isEqualTo(ProjectStatus.FAILED);
        assertThat(entry.getLastError()).contains("16").contains(String.valueOf(DIMENSION));
        assertThat(daoProvider.get("wide")).isEmpty();
    }

    @Test
    void aModelDriftBlocksTheSearchWithAnActionableError() throws Exception {
        registry.registerProject("drift", projectDir("drift", "embeddingModel: project-model\n"));
        // the index was written with another model
        new IndexMetaStore(Path.of(cfg.getEmbeddingStoreLucene().getIndexPath()))
                .write("drift", new IndexEmbeddingMeta("other-model", DIMENSION, 10, "t"));
        registry.refreshStats("drift");

        ProjectEntry entry = registry.entry("drift").orElseThrow();
        assertThat(entry.isEmbeddingMismatch()).isTrue();
        assertThat(entry.getIndexedModel()).isEqualTo("other-model");
        assertThat(registry.isSearchable("drift")).isFalse();
        assertThatThrownBy(() -> registry.ensureSearchable("drift"))
                .isInstanceOf(EmbeddingMismatchException.class)
                .hasMessageContaining("other-model")
                .hasMessageContaining("project-model");
    }

    @Test
    void recordingTheIndexMetaClearsADriftAndWritesTheProjectModel() throws Exception {
        registry.registerProject("rec", projectDir("rec", "embeddingModel: project-model\n"));
        IndexMetaStore metaStore = new IndexMetaStore(Path.of(cfg.getEmbeddingStoreLucene().getIndexPath()));
        metaStore.write("rec", new IndexEmbeddingMeta("other-model", DIMENSION, 1, "t"));
        registry.refreshStats("rec");
        assertThat(registry.entry("rec").orElseThrow().isEmbeddingMismatch()).isTrue();

        registry.recordIndexMeta("rec");

        assertThat(metaStore.read("rec")).map(IndexEmbeddingMeta::model).contains("project-model");
        assertThat(registry.entry("rec").orElseThrow().isEmbeddingMismatch()).isFalse();
        assertThat(registry.isSearchable("rec")).isFalse();   // READY is still set by the pipeline
    }

    @Test
    void aMissingMetaIsOnlyAWarning() throws Exception {
        registry.registerProject("legacy", projectDir("legacy", ""));

        ProjectEntry entry = registry.entry("legacy").orElseThrow();
        assertThat(entry.isEmbeddingMismatch()).isFalse();
        assertThat(entry.getIndexedModel()).isNull();
    }

    @Test
    void reloadingTheDefinitionRebuildsTheDaoWithTheNewModel() throws Exception {
        Path dir = projectDir("switch", "embeddingModel: first-model\n");
        registry.registerProject("switch", dir);
        EmbeddingModel first = models.get("first-model");

        Files.writeString(dir.resolve("prjxp.yaml"), "name: switch\nembeddingModel: second-model\n");
        registry.reloadDefinition("switch");

        daoProvider.get("switch").orElseThrow().searchVector("q", Map.of(), 5);

        verify(first, never()).embed(anyString());
        verify(models.get("second-model")).embed("PREFIX: q");
    }

    @Test
    void aQueryPromptOnlyOverrideKeepsTheGlobalModel() throws Exception {
        registry.registerProject("prompted", projectDir("prompted", "embeddingQueryPrompt: \"\"\n"));

        daoProvider.get("prompted").orElseThrow().searchVector("q", Map.of(), 5);

        verify(globalModel).embed("q");   // global model, but no prefix
    }
}
