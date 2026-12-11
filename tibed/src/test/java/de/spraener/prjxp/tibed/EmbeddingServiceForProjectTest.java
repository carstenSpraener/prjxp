package de.spraener.prjxp.tibed;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.common.config.PrjXPConfig;
import de.spraener.prjxp.common.config.PrjXPJsonStreamProvider;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.errorlog.PxLogService;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.common.transfer.TransferPasswordResolver;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.tibed.config.EmbeddingStoreSupplier;
import de.spraener.prjxp.tibed.signature.SignatureBatch;
import de.spraener.prjxp.tibed.semantic.SemanticGraphBatch;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.store.embedding.EmbeddingStore;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Phase 01 (DockerHub): {@link EmbeddingService#executeForProject(ProjectDefinition, EmbeddingStore)}
 * must run the embedding pipeline for an explicitly given project + store (hub in-process use).
 */
@ExtendWith(MockitoExtension.class)
class EmbeddingServiceForProjectTest {

    @Mock
    PxLogService logService;

    @Mock
    EmbeddingExecutor embedder;

    @Mock
    EmbeddingStoreSupplier storeSupplier;

    @Mock
    PrjXPJsonStreamProvider streamProvider;

    @Mock
    TransferPasswordResolver transferPasswordResolver;

    @Mock
    StoreIdChecker storeIdChecker;

    @Mock
    PrjXPConfig cfg;

    private final ObjectMapper objMapper = new ObjectMapper();

    @TempDir
    Path tempDir;

    private EmbeddingService service;

    @BeforeEach
    void setUp() {
        // lenient: the enrich-only test never touches the transfer config (ingestion is skipped).
        lenient().when(cfg.getTransfer()).thenReturn(new PrjXPConfig.TransferConfig());
        service = new EmbeddingService(logService, objMapper, embedder, storeSupplier,
                streamProvider, transferPasswordResolver, storeIdChecker, cfg,
                mock(SemanticGraphBatch.class), mock(AstNeighboursLoader.class),
                mock(SignatureBatch.class));
    }

    private ProjectDefinition projectWithJsonl(String name) throws Exception {
        Path jsonl = tempDir.resolve(name + ".jsonl");
        Files.writeString(jsonl, "{\"id\":\"chunk-1\",\"content\":\"int x = 42;\"}");
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName(name);
        pd.setRootDir(tempDir.toString());
        pd.setJsonlFile(jsonl.toString());
        return pd;
    }

    @SuppressWarnings("unchecked")
    private EmbeddingStore<TextSegment> stubStreamAndImport(ProjectDefinition pd) throws Exception {
        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        when(streamProvider.getTransferJsonlStream(pd.getJsonlFile(), null))
                .thenReturn(java.util.stream.Stream.of("{\"id\":\"chunk-1\",\"content\":\"int x = 42;\"}"));
        when(storeIdChecker.needsImport(eq(store), eq("chunk-1"), eq(pd.getName()))).thenReturn(true);
        return store;
    }

    @Test
    void executeForProjectStampsChunkWithGivenProjectAndChecksImportAgainstIt() throws Exception {
        ProjectDefinition pd = projectWithJsonl("projA");
        EmbeddingStore<TextSegment> store = stubStreamAndImport(pd);

        service.executeForProject(pd, store);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PxChunk>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder).execute(eq(store), captor.capture(), any());
        assertThat(captor.getValue()).hasSize(1);
        assertThat(captor.getValue().get(0).getId()).isEqualTo("chunk-1");
        assertThat(captor.getValue().get(0).getProject()).isEqualTo("projA");
        verify(storeIdChecker).needsImport(eq(store), eq("chunk-1"), eq("projA"));
    }

    @Test
    void aSuccessfulIngestionRecordsTheEmbeddingModelNextToTheIndex() throws Exception {
        PrjXPConfig realCfg = new PrjXPConfig();
        realCfg.getEmbedding().setModelName("test-model");
        realCfg.getEmbeddingStoreLucene().setIndexPath(tempDir.resolve("lucene-index").toString());
        realCfg.getEmbeddingStoreLucene().setVectorDimension(3);
        service = new EmbeddingService(logService, objMapper, embedder, storeSupplier,
                streamProvider, transferPasswordResolver, storeIdChecker, realCfg,
                mock(SemanticGraphBatch.class), mock(AstNeighboursLoader.class),
                mock(SignatureBatch.class));

        ProjectDefinition pd = projectWithJsonl("projMeta");
        EmbeddingStore<TextSegment> store = stubStreamAndImport(pd);

        service.executeForProject(pd, store);

        var meta = new de.spraener.prjxp.common.embedding.IndexMetaStore(
                java.nio.file.Path.of(realCfg.getEmbeddingStoreLucene().getIndexPath())).read("projMeta");
        assertThat(meta).isPresent();
        assertThat(meta.orElseThrow().model()).isEqualTo("test-model");
        assertThat(meta.orElseThrow().dimension()).isEqualTo(3);
    }

    @Test
    void aFailedIngestionWritesNoEmbeddingMeta() throws Exception {
        PrjXPConfig realCfg = new PrjXPConfig();
        realCfg.getEmbedding().setModelName("test-model");
        realCfg.getEmbeddingStoreLucene().setIndexPath(tempDir.resolve("lucene-index").toString());
        service = new EmbeddingService(logService, objMapper, embedder, storeSupplier,
                streamProvider, transferPasswordResolver, storeIdChecker, realCfg,
                mock(SemanticGraphBatch.class), mock(AstNeighboursLoader.class),
                mock(SignatureBatch.class));

        ProjectDefinition pd = projectWithJsonl("projFail");
        EmbeddingStore<TextSegment> store = stubStreamAndImport(pd);
        org.mockito.Mockito.doThrow(new IllegalStateException("provider down"))
                .when(embedder).execute(org.mockito.ArgumentMatchers.eq(store),
                        org.mockito.ArgumentMatchers.anyList(), org.mockito.ArgumentMatchers.any());

        service.executeForProject(pd, store);

        assertThat(new de.spraener.prjxp.common.embedding.IndexMetaStore(
                java.nio.file.Path.of(realCfg.getEmbeddingStoreLucene().getIndexPath())).read("projFail")).isEmpty();
    }

    @Test
    void executeResolvesActiveProjectAndUsesSupplierStore() throws Exception {
        ProjectDefinition pd = projectWithJsonl("projA");
        when(cfg.getActiveProject()).thenReturn(Optional.of(pd));
        EmbeddingStore<TextSegment> store = stubStreamAndImport(pd);
        when(storeSupplier.getStore("projA")).thenReturn(store);

        service.execute();

        verify(embedder).execute(eq(store), anyList(), any());
    }

    /**
     * Phase 06 bug fix: the reader must open the stream from {@code resolvedJsonlFile()}
     * (rootDir-relative), mirroring the writer — not from the raw CWD-relative jsonlFile.
     */
    @Test
    void streamIsOpenedFromResolvedJsonlFile() throws Exception {
        Path jsonl = tempDir.resolve("px-chunks.jsonl");
        Files.writeString(jsonl, "{\"id\":\"chunk-1\",\"content\":\"int x = 42;\"}");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("projB");
        pd.setRootDir(tempDir.toString());
        pd.setJsonlFile("px-chunks.jsonl");   // relative — must be resolved against rootDir

        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        when(streamProvider.getTransferJsonlStream(tempDir.resolve("px-chunks.jsonl").toString(), null))
                .thenReturn(java.util.stream.Stream.of("{\"id\":\"chunk-1\",\"content\":\"int x = 42;\"}"));
        when(storeIdChecker.needsImport(eq(store), eq("chunk-1"), eq("projB"))).thenReturn(true);

        service.executeForProject(pd, store);

        verify(streamProvider).getTransferJsonlStream(tempDir.resolve("px-chunks.jsonl").toString(), null);
        verify(embedder).execute(eq(store), anyList(), any());   // the resolved stream was actually consumed
    }

    @Test
    void nullJsonlFileKeepsStdinBehavior() throws Exception {
        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("projC");
        pd.setRootDir(tempDir.toString());
        pd.setJsonlFile(null);   // null/blank -> resolvedJsonlFile() is null -> stdin, as before

        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        when(streamProvider.getTransferJsonlStream(null, null))
                .thenReturn(java.util.stream.Stream.of("{\"id\":\"chunk-1\",\"content\":\"int x = 42;\"}"));
        when(storeIdChecker.needsImport(eq(store), eq("chunk-1"), eq("projC"))).thenReturn(true);

        service.executeForProject(pd, store);

        verify(streamProvider).getTransferJsonlStream(null, null);   // behavior preserved for null/blank
    }

    /**
     * The configured batch size is a free per-project choice (prjxp.yaml tibedBatchSize) — values above
     * the old hard cap of 32 must be honored as-is. Provider limits surface per-batch in embedChunk,
     * not via a global clamp.
     */
    @Test
    void configuredBatchSizeIsUsedAsIs() throws Exception {
        Path jsonl = tempDir.resolve("big.jsonl");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 100; i++) {
            sb.append("{\"id\":\"chunk-").append(i).append("\",\"content\":\"int x = ").append(i).append(";\"}\n");
        }
        Files.writeString(jsonl, sb.toString());

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("projD");
        pd.setRootDir(tempDir.toString());
        pd.setJsonlFile(jsonl.toString());
        pd.setTibedBatchSize(500);   // above the old hard cap of 32 — must be honored

        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        when(streamProvider.getTransferJsonlStream(jsonl.toString(), null))
                .thenReturn(Files.readAllLines(jsonl).stream());
        when(storeIdChecker.needsImport(eq(store), anyString(), eq("projD"))).thenReturn(true);

        service.executeForProject(pd, store);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PxChunk>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder, times(1)).execute(eq(store), captor.capture(), any());   // 100 chunks fit into one batch of 500
        assertThat(captor.getValue()).hasSize(100);
    }

    /** Phase 04: the ast-neighbours sidecar is merged into the chunk metadata before embedding. */
    @Test
    void mergesAstNeighboursSidecarIntoChunkMetadata() throws Exception {
        ProjectDefinition pd = projectWithJsonl("projF");
        EmbeddingStore<TextSegment> store = stubStreamAndImport(pd);
        AstNeighboursLoader loader = mock(AstNeighboursLoader.class);
        when(loader.load(pd)).thenReturn(java.util.Map.of("chunk-1", List.of("de.ex.A", "de.ex.B")));

        serviceWithLoader(loader).executeForProject(pd, store);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PxChunk>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder).execute(eq(store), captor.capture(), any());
        assertThat(captor.getValue().get(0).getMetadata())
                .containsEntry(de.spraener.prjxp.common.graph.SignatureMetadata.AST_NEIGHBOURS,
                        "de.ex.A" + de.spraener.prjxp.common.graph.SignatureMetadata.LIST_SEPARATOR + "de.ex.B");
    }

    /** Phase 04: without a sidecar (or without an entry for the chunk) no metadata key is invented. */
    @Test
    void withoutSidecarNoAstNeighboursMetadata() throws Exception {
        ProjectDefinition pd = projectWithJsonl("projG");
        EmbeddingStore<TextSegment> store = stubStreamAndImport(pd);
        AstNeighboursLoader loader = mock(AstNeighboursLoader.class);
        when(loader.load(pd)).thenReturn(java.util.Map.of());

        serviceWithLoader(loader).executeForProject(pd, store);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PxChunk>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder).execute(eq(store), captor.capture(), any());
        assertThat(captor.getValue().get(0).getMetadata())
                .doesNotContainKey(de.spraener.prjxp.common.graph.SignatureMetadata.AST_NEIGHBOURS);
    }

    private EmbeddingService serviceWithLoader(AstNeighboursLoader loader) {
        return new EmbeddingService(logService, objMapper, embedder, storeSupplier,
                streamProvider, transferPasswordResolver, storeIdChecker, cfg,
                mock(SemanticGraphBatch.class), loader, mock(SignatureBatch.class));
    }

    @Test
    void nonPositiveBatchSizeFallsBackToOne() throws Exception {        Path jsonl = tempDir.resolve("two.jsonl");
        Files.writeString(jsonl, "{\"id\":\"chunk-1\",\"content\":\"int x = 1;\"}\n"
                + "{\"id\":\"chunk-2\",\"content\":\"int x = 2;\"}\n");

        ProjectDefinition pd = new ProjectDefinition();
        pd.setName("projE");
        pd.setRootDir(tempDir.toString());
        pd.setJsonlFile(jsonl.toString());
        pd.setTibedBatchSize(0);   // invalid — must fall back to 1, not crash BatchingUtils.pack

        EmbeddingStore<TextSegment> store = mock(EmbeddingStore.class);
        when(streamProvider.getTransferJsonlStream(jsonl.toString(), null))
                .thenReturn(Files.readAllLines(jsonl).stream());
        when(storeIdChecker.needsImport(eq(store), anyString(), eq("projE"))).thenReturn(true);

        service.executeForProject(pd, store);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<PxChunk>> captor = ArgumentCaptor.forClass(List.class);
        verify(embedder, times(2)).execute(eq(store), captor.capture(), any());   // two batches of one
        assertThat(captor.getAllValues()).allSatisfy(batch -> assertThat(batch).hasSize(1));
    }

    /**
     * Enrich-only mode: the ingestion (JSONL read + embedding) is skipped, but the enrichment
     * batches (semantic graph + signatures) still run against the existing index. This is what
     * makes the gamma calibration runnable against a copied index without re-embedding.
     */
    @Test
    void enrichOnlySkipsIngestionButRunsEnrichment() throws Exception {
        PrjXPConfig enrichCfg = mock(PrjXPConfig.class);
        when(enrichCfg.isEnrichOnly()).thenReturn(true);
        when(enrichCfg.getSemanticGraph()).thenReturn(new PrjXPConfig.SemanticGraphConfig());
        when(enrichCfg.getSignature()).thenReturn(new PrjXPConfig.SignatureConfig());

        SemanticGraphBatch semanticGraphBatch = mock(SemanticGraphBatch.class);
        SignatureBatch signatureBatch = mock(SignatureBatch.class);
        EmbeddingService enrichService = new EmbeddingService(
                logService, objMapper, embedder, storeSupplier,
                streamProvider, transferPasswordResolver, storeIdChecker, enrichCfg,
                semanticGraphBatch, mock(AstNeighboursLoader.class), signatureBatch);

        ProjectDefinition pd = projectWithJsonl("projH");
        LuceneEmbeddingStore store = mock(LuceneEmbeddingStore.class);

        enrichService.executeForProject(pd, store);

        // Ingestion skipped: no embedding happens.
        verify(embedder, never()).execute(any(), anyList(), any());
        // Enrichment ran against the existing index.
        verify(semanticGraphBatch).run(eq("projH"), any(LuceneEmbeddingStore.class), any());
        verify(signatureBatch).run(eq("projH"), any(LuceneEmbeddingStore.class));
    }
}
