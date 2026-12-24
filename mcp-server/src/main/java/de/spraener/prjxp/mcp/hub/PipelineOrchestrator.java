package de.spraener.prjxp.mcp.hub;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.spraener.prjxp.chuno.ChunkProcess;
import de.spraener.prjxp.common.config.ProjectDefinition;
import de.spraener.prjxp.common.embedding.ProjectEmbeddingModelResolver;
import de.spraener.prjxp.common.model.ChunkPathPreference;
import de.spraener.prjxp.common.model.EmbeddedChunkRecord;
import de.spraener.prjxp.common.model.PxChunk;
import de.spraener.prjxp.lucene.LuceneEmbeddingStore;
import de.spraener.prjxp.mcp.hub.dep.EmbedDependencyService;
import de.spraener.prjxp.tibed.EmbeddingCompatibilityChecker;
import de.spraener.prjxp.tibed.EmbeddingCompatibilityChecker.CheckReport;
import de.spraener.prjxp.tibed.EmbeddingCompatibilityChecker.Verdict;
import de.spraener.prjxp.tibed.EmbeddingExecutor;
import de.spraener.prjxp.tibed.EmbeddingExportService;
import de.spraener.prjxp.tibed.EmbeddingService;
import de.spraener.prjxp.tibed.progress.ProgressListener;
import de.spraener.prjxp.tibed.signature.SignatureBatch;
import de.spraener.prjxp.tibed.semantic.SemanticGraphBatch;
import dev.langchain4j.data.embedding.Embedding;
import dev.langchain4j.data.segment.TextSegment;
import dev.langchain4j.model.embedding.EmbeddingModel;
import dev.langchain4j.store.embedding.filter.Filter;
import dev.langchain4j.store.embedding.filter.comparison.IsEqualTo;
import dev.langchain4j.store.embedding.filter.comparison.IsIn;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Hub pipeline: a single FIFO worker running chunk → embed (export) → swap per project,
 * driving the registry's lifecycle status. The old index stays in place (project stays
 * searchable) until the new embeddings are fully computed; only the final swap
 * (scoped removeAll + batched import) is briefly offline. Also self-heals on startup:
 * projects whose chunks are already in the shared index go straight to READY,
 * everything else runs the full pipeline.
 */
@Component
@ConditionalOnProperty(name = "prjxp.hub.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PipelineOrchestrator implements ImportHandler {

    private static final Logger log = LoggerFactory.getLogger(PipelineOrchestrator.class);

    /**
     * Reindex progress scale on the shared 0-100 axis: 10% for chunking, 70% for embedding,
     * 20% for storing (the swap import). The scope (chunk count) is known after chunking,
     * so embedding and storing report granular progress within their reserved bands.
     */
    private static final int CHUNKING_END = 10;
    private static final int EMBEDDING_END = 80;
    private static final int STORING_END = 100;

    /**
     * Enrichment phase scale: the bar RESETS to 0 for this phase (it does not carry over from
     * the 0-100 reindex scale). The semantic graph (dominated by the kNN search) maps to
     * 0-95, the signatures to 95-100.
     */
    private static final int ENRICHING_GRAPH_END = 95;

    /** Minimum wall time between two enrichment progress writes (the kNN loop fires ~28,000 ticks). */
    private static final long ENRICHMENT_PROGRESS_INTERVAL_MS = 250;

    private final HubProjectRegistry registry;
    private final ChunkProcess chunkProcess;          // Phase 01: now a bean in the hub app
    private final EmbeddingExportService exportService;  // chunk JSONL -> EmbeddedChunkRecord JSONL (temp file)
    private final EmbeddingCompatibilityChecker compatibilityChecker;  // cross-platform embedding validation
    private final EmbeddingModel embeddingModel;      // for compatibility checks
    private final LuceneEmbeddingStore luceneStore;   // shared bean
    private final HubProperties hubProps;              // compatibility thresholds & sample size
    private final ObjectMapper objMapper;               // for reading EmbeddedChunkRecord from JSONL
    private final EmbeddingExecutor embedder;           // compute-only embed() (no store write) — live updates
    private final LiveUpdateScanner scanner;            // Phase 02: read-only change detection — live updates

    /** Resolves the per-project embedding model (setter-injected; absent in standalone/test setups). */
    private ProjectEmbeddingModelResolver embeddingResolver;

    @Autowired(required = false)
    public void setEmbeddingResolver(ProjectEmbeddingModelResolver embeddingResolver) {
        this.embeddingResolver = embeddingResolver;
    }

    /** The model that embeds the project's chunks; null only in setups without an embedding configuration. */
    private String enrichmentModelOf(ProjectDefinition def) {
        return embeddingResolver == null ? null : embeddingResolver.profileOf(def).modelName();
    }

    /** The model used for the pre-embedded compatibility check (must be the project's model). */
    private EmbeddingModel compatibilityModelOf(ProjectDefinition def) {
        return embeddingResolver == null ? embeddingModel : embeddingResolver.modelFor(def);
    }

    /** FIFO: single worker — the Lucene index allows only one writer at a time. */
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "prjxp-pipeline");
        t.setDaemon(true);
        return t;
    });

    /**
     * Names with a pipeline task queued or running, mapped to a per-task token — enqueue is idempotent
     * per name (no double runs); a re-import supersedes any in-flight run of the same name.
     */
    private final Map<String, Object> inFlight = new ConcurrentHashMap<>();

    /** Pipeline listeners (Spring injects all beans; empty when none). Setter-injected to keep the constructor stable. */
    private volatile List<PipelineListener> listeners = List.of();

    /** The run currently executing on the pipeline thread (null between runs). */
    private volatile PipelineRun currentRun;

    @Autowired(required = false)
    public void setPipelineListeners(List<PipelineListener> listeners) {
        this.listeners = List.copyOf(listeners);
    }

    /**
     * Tibed's in-process embedder (project-stamp + dedup + store write). Setter-injected to keep the
     * 8-arg constructor stable; a null value (no bean) disables document-embedding runs gracefully.
     */
    private EmbeddingService embeddingService;

    @Autowired(required = false)
    public void setEmbeddingService(EmbeddingService embeddingService) {
        this.embeddingService = embeddingService;
    }

    /**
     * Post-storage enrichment (semantic graph + signatures). Setter-injected to keep the constructor
     * stable; null batches (no bean) skip the step. It must run on the swapped index — the semantic
     * neighbours come from the stored vectors, not from the chunk JSONL.
     */
    private SemanticGraphBatch semanticGraphBatch;

    private SignatureBatch signatureBatch;

    @Autowired(required = false)
    public void setEnrichmentBatches(SemanticGraphBatch semanticGraphBatch, SignatureBatch signatureBatch) {
        this.semanticGraphBatch = semanticGraphBatch;
        this.signatureBatch = signatureBatch;
    }

    /**
     * Dependency-embedding materializer. Setter-injected to keep the constructor stable;
     * a null value (no bean, e.g. hub disabled) disables dependency materialization gracefully.
     * {@code @Lazy} breaks the creation cycle orchestrator -> embedDependencyService ->
     * libraryMaterializer -> orchestrator (LibraryMaterializer enqueues materialized libraries):
     * a proxy is injected and the real bean resolved on first use, after all beans exist.
     */
    private EmbedDependencyService embedDependencyService;

    @Autowired(required = false)
    public void setEmbedDependencyService(@Lazy EmbedDependencyService embedDependencyService) {
        this.embedDependencyService = embedDependencyService;
    }

    @PreDestroy
    public void shutdown() {
        worker.shutdown();
        try {
            if (!worker.awaitTermination(5, TimeUnit.SECONDS)) {
                worker.shutdownNow();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            worker.shutdownNow();
        }
    }

    @Override
    public void onImported(String name, Path projectDir) {
        if (registry.entry(name).isPresent()) {
            registry.unregisterProject(name);   // re-import: drop stale DAO/entry first
        }
        registry.registerProject(name, projectDir);   // status IMPORTING
        if (inFlight.containsKey(name)) {
            enqueueForced(name);   // reindex still in flight -> the index data would be stale; supersede instead of skipping
            return;
        }
        if (hasIndexedChunks(name)) {
            registry.setStatus(name, ProjectStatus.READY, null);
            log.info("Imported project '{}' already has index entries — skipping pipeline and marking READY", name);
            return;
        }
        enqueueForced(name);   // no index data yet -> run full pipeline
    }

    @Override
    public void onFailed(String name, String error) {
        if (registry.entry(name).isPresent()) {
            registry.setStatus(name, ProjectStatus.FAILED, error);
        } else {
            log.warn("Import failed for unregistered project '{}': {}", name, error);
        }
    }

    /** Queues the full pipeline (chunk → embed → swap) for a registered project; idempotent per name. */
    public void enqueue(String name) {
        Object token = new Object();
        if (inFlight.putIfAbsent(name, token) != null) {
            return;   // already queued/running — never double-run a project's pipeline
        }
        submit(PipelineRun.root(name), token);
    }

    /** Like {@link #enqueue} but supersedes a queued/running pipeline of the same name (tar re-import, embedded import). */
    public void enqueueForced(String name) {
        Object token = new Object();
        inFlight.put(name, token);
        submit(PipelineRun.root(name), token);
    }

    /**
     * Queues a live update for a registered LIVE project. Idempotent per name via the shared
     * {@code inFlight} map: a full reindex or another live update already in flight is never
     * superseded. Sets {@code embeddingInFlight} so the scheduler skips the project until done.
     */
    public void enqueueLiveUpdate(String name) {
        Object token = new Object();
        if (inFlight.putIfAbsent(name, token) != null) {
            return;   // a run is already in flight for this name — skip
        }
        registry.entry(name).ifPresent(e -> e.setEmbeddingInFlight(true));
        submit(new PipelineRun(name, 1, new HashSet<>(),
                (runName, def) -> runLiveUpdate(runName, def), true), token);
    }

    /**
     * Queues a DocPipe-only chain for a registered project: documentation generation + document
     * embedding, WITHOUT re-chunking or re-embedding the code (the "DocPipe" button). The code
     * index stays in place throughout, so the project remains searchable. Idempotent per name
     * like {@link #enqueue} — a full reindex already in flight is never superseded.
     */
    public void enqueueDocPipe(String name) {
        Object token = new Object();
        if (inFlight.putIfAbsent(name, token) != null) {
            return;   // already queued/running — never double-run
        }
        submit(docPipeRun(name), token);
    }

    /**
     * Phase-1 run of a DocPipe-only chain: a fresh chain (new ledger) whose work only marks the
     * documentation phase. The actual DocPipe run happens in the pipeline listener (single source
     * of truth), which then schedules the document-embedding retrigger — exactly like after a root
     * run, but without the code pipeline.
     */
    private PipelineRun docPipeRun(String name) {
        return new PipelineRun(name, 1, new HashSet<>(), (runName, def) -> {
            registry.setReindexStatus(runName, ReindexStatus.DOCPIPE);
            registry.setReindexProgress(runName, 0);
        });
    }

    private void submit(PipelineRun run, Object token) {
        worker.submit(() -> {
            try {
                runPipeline(run);
            } finally {
                inFlight.remove(run.name(), token);   // only if this task is still the current one for the name
            }
        });
    }

    /**
     * Schedules a retrigger run for the chain of the currently executing run. Must be called from
     * within a listener callback (pipeline thread). Returns immediately — the FIFO worker picks it up.
     * The retrigger inherits the chain's trigger ledger, so listeners that already fired do not fire again.
     */
    public void scheduleRetrigger(String name, PipelineWork work) {
        PipelineRun current = currentRun;
        if (current == null || !current.name().equals(name)) {
            log.warn("scheduleRetrigger for '{}' outside of its run — ignoring", name);
            return;
        }
        PipelineRun next = current.nextPhase(work);
        current.noteRetriggerScheduled();
        Object token = new Object();
        inFlight.put(name, token);   // forced: the current run's token is still present (removed only after its runPipeline returns)
        submit(next, token);
    }

    /**
     * Schedules a retrigger run that chunks the documents from the given source and embeds them as an
     * ADDITION to the project's index (file-scoped reset via {@link DocumentSource#DOCPIPE_GENERATED}
     * + the re-embedded file paths — code chunks and other documents are never wiped). Called from
     * listener callbacks; returns immediately (FIFO queue).
     */
    public void scheduleEmbedding(String name, DocumentSource source) {
        scheduleRetrigger(name, (runName, def) -> runDocumentEmbedding(runName, def, source));
    }

    /**
     * The document-embedding run: resolves the source's (root-relative) paths, chunks them (markdown
     * whitelisted), performs a file-scoped reset (only the previously generated document chunks of
     * the re-embedded files — code chunks and other documents are untouched), stamps the new chunks
     * and embeds them additively.
     */
    private void runDocumentEmbedding(String name, ProjectDefinition def, DocumentSource source) throws Exception {
        log.info("Document embedding for '{}' started", name);
        if (embeddingService == null) {
            log.warn("EmbeddingService not available — skipping document embedding for '{}'", name);
            return;
        }
        registry.setReindexStatus(name, ReindexStatus.EMBEDDING);
        registry.setReindexProgress(name, 0);
        Path root = Path.of(def.getRootDir()).toAbsolutePath().normalize();
        List<Path> files = source.documentStream()
                .map(p -> root.resolve(p).normalize())
                .filter(Files::isRegularFile)
                .toList();
        if (files.isEmpty()) {
            log.info("Document embedding for '{}': no files from source — nothing to do", name);
            return;
        }

        List<PxChunk> chunks = chunkProcess.executeForFiles(withMarkdownWhitelisted(def), files);
        if (chunks.isEmpty()) {
            log.info("Document embedding for '{}': chunker produced no chunks — nothing to do", name);
            return;
        }

        // File-scoped reset: remove only the previously generated document chunks of the files
        // being re-embedded in this run. The manifest lists only (re)generated documents, so a
        // doc-wide reset would wipe documents that were NOT regenerated and are therefore not
        // re-added (they would vanish from the index). Code chunks are never touched (the
        // docpipe_generated guard) and neither are other documents (the file guard).
        // metadataFieldKey() maps the logical key to the indexed field (pxchunk_metadata.* prefix).
        Set<String> filesToReset = chunks.stream()
                .map(PxChunk::getFile)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        if (!filesToReset.isEmpty()) {
            Filter docReset = new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name)
                    .and(new IsEqualTo(PxChunk.metadataFieldKey(DocumentSource.DOCPIPE_GENERATED), "true"))
                    .and(new IsIn(PxChunk.PXCHUNK_FILE, filesToReset));
            luceneStore.removeAll(docReset);
        }

        chunks.forEach(c -> {
            c.getMetadata().put(DocumentSource.DOCPIPE_GENERATED, "true");
            c.setProject(name);   // stamp (multi-project store separation)
        });

        embeddingService.embedChunks(luceneStore, def, chunks);
        registry.setReindexProgress(name, 100);
    }

    /** Copy of the definition with "md" ensured in the chuno whitelist (the original is registry-owned — never mutate it). */
    private ProjectDefinition withMarkdownWhitelisted(ProjectDefinition def) {
        ProjectDefinition copy = new ProjectDefinition();
        copy.setName(def.getName());
        copy.setRootDir(def.getRootDir());
        copy.setJsonlFile(def.getJsonlFile());
        copy.setChunoWhiteList(appendWhitelistEntry(def.getChunoWhiteList(), "md"));
        copy.setTibedBatchSize(def.getTibedBatchSize());
        copy.setTibedResetStore(false);   // never a full reset here — the doc-scoped reset is precise
        copy.setEmbeddingsFile(def.getEmbeddingsFile());
        copy.setPrompt(def.getPrompt());
        copy.setFulltext(def.isFulltext());
        return copy;
    }

    /** Appends {@code entry} to a comma-separated whitelist unless it is already present (case-insensitive). */
    private String appendWhitelistEntry(String whitelist, String entry) {
        if (whitelist == null || whitelist.isBlank()) { return entry; }
        for (String part : whitelist.split(",")) {
            if (part.trim().equalsIgnoreCase(entry)) { return whitelist; }   // already present
        }
        return whitelist + "," + entry;
    }

    private void runPipeline(PipelineRun run) {
        String name = run.name();
        currentRun = run;
        try {
            ProjectDefinition def = registry.definitionOf(name);
            if (def == null) {
                return;
            }
            log.info("Pipeline run started for '{}' — {} (phase {})", name, describeRun(run), run.phase());

            registry.setEmbeddingPhase(name, run.phase());
            if (run.isLiveUpdate()) {
                registry.entry(name).ifPresent(e -> {
                    e.setEmbeddingRunning(true);   // the Web UI's update indicator shows only for the running project
                    e.setLiveUpdateProgress(0);
                });
            } else {
                dispatchStart(run);   // live updates fire no PipelineListener (no DocPipe)
            }

            // Trigger dependency materialization for root runs (non-blocking — dedicated executor).
            // syncFor is a no-op when embedDependencies=false, so this is safe to call unconditionally.
            // Retrigger runs (work != null) do NOT re-trigger materialization.
            if (run.work() == null && embedDependencyService != null) {
                embedDependencyService.syncFor(name);
            }

            boolean success;
            try {
                if (run.work() != null) {
                    run.work().execute(name, def);          // retrigger work (later phase)
                    success = true;
                } else if (isPreEmbedded(def)) {
                    success = runPreEmbeddedPipeline(name, def);
                } else {
                    success = runStandardPipeline(name, def);
                }
            } catch (Exception e) {
                e.printStackTrace();
                log.error("Pipeline failed for project '{}': {}", name, e.toString());
                if (run.isLiveUpdate()) {
                    // keep the old index: the project stays searchable, the scheduler retries next cycle
                    registry.setStatus(name, ProjectStatus.READY, "Live update failed: " + e.getMessage());
                    registry.entry(name).ifPresent(this::backOffFailedLiveUpdate);
                } else {
                    registry.setStatus(name, ProjectStatus.FAILED, String.valueOf(e.getMessage()));
                    registry.setReindexStatus(name, ReindexStatus.FAILED);
                }
                return;   // no finish dispatch on failure — listeners must not act on a broken run
            }

            if (!success) {
                return;   // keep-old-index soft failure: the terminal status was set inside the pipeline; no finish dispatch
            }

            if (!run.isLiveUpdate()) {
                dispatchFinished(run);   // live updates fire no PipelineListener (no DocPipe)
            }

            // Post-storage enrichment: it needs the complete swapped index, and DocPipe retriggers
            // may still add document chunks — so it runs once, at the end of the project's chain.
            boolean enrichmentRuns = (run.isLiveUpdate() || run.retriggersScheduled() == 0)
                    && (semanticGraphBatch != null || signatureBatch != null);
            if (enrichmentRuns && !run.isLiveUpdate()) {
                // The index is complete; the enrichment phase gets its own 0-100 bar (per-phase reset).
                // Live updates never get an ENRICHING phase (the UI shows the live-update indicator instead).
                registry.setReindexStatus(name, ReindexStatus.ENRICHING);
                registry.setReindexProgress(name, 0);
            }
            String enrichmentWarning = enrichmentRuns
                    ? runEnrichment(name, enrichmentModelOf(def), !run.isLiveUpdate())
                    : null;

            // Only a FULL (re)build may claim the whole index was produced with the project's
            // model. A live update re-embeds just the changed files — stamping the meta there
            // would falsely vouch for the thousands of untouched vectors still in the index.
            if (!run.isLiveUpdate() && run.retriggersScheduled() == 0) {
                registry.recordIndexMeta(name);
            }

            if (run.isLiveUpdate()) {
                registry.setStatus(name, ProjectStatus.READY, enrichmentWarning);   // stays searchable; no reindex status churn
                registry.entry(name).ifPresent(e -> {
                    e.setCurrentIntervalMs(hubProps.getLiveUpdateBaseIntervalMs());
                    e.setRescanRequested(true);   // scheduler rescans <= 30 s (Phase 04)
                });
            } else if (run.retriggersScheduled() == 0) {
                registry.setStatus(name, ProjectStatus.READY, enrichmentWarning);
                registry.setReindexStatus(name, ReindexStatus.COMPLETE);
                registry.setReindexProgress(name, STORING_END);
            } else {
                log.info("Project '{}' chain continues: {} retrigger run(s) scheduled", name, run.retriggersScheduled());
            }
        } finally {
            currentRun = null;
            registry.entry(name).ifPresent(e -> {
                e.setEmbeddingInFlight(false);   // release the scheduler's skip
                e.setEmbeddingRunning(false);    // release the Web UI's update indicator
            });
            wipeIfDeregistered(name);   // race guard: marker removed mid-run -> the entry is gone, wipe what we wrote
            registry.refreshStats(name);   // the index may have changed — refresh the in-memory stats for the Web UI
        }
    }

    /**
     * Writes the two null-LLM enrichment layers into the swapped index: semantic neighbours +
     * semantic clusters ({@link SemanticGraphBatch}), then TF-IDF/c-TF-IDF keywords
     * ({@link SignatureBatch}) — in that order, because the cluster keywords fall back to the
     * semantic cluster id.
     * <p>
     * Failure is not fatal: the content is already searchable, so the project stays READY and only
     * a warning is surfaced. Returns the warning text (null on success or when nothing is wired).
     * <p>
     * {@code reportProgress} is true for full (re)builds, whose enrichment phase owns a fresh
     * 0-100 bar (status ENRICHING, set by the caller). Live updates pass false: they must not
     * churn the reindex progress of the (COMPLETE) status they run under.
     */
    private String runEnrichment(String name, String embeddingModel, boolean reportProgress) {
        if (semanticGraphBatch == null && signatureBatch == null) {
            return null;
        }
        long start = System.currentTimeMillis();
        log.info("Enrichment for '{}' started (semantic graph + signatures)", name);
        long[] last = new long[]{ -1, 0 };   // [last reported percent, last write time (ms)]
        ProgressListener graphListener = reportProgress
                ? (done, total) -> reportEnrichmentProgress(name,
                        mapPhaseProgress(done, total, 0, ENRICHING_GRAPH_END), last)
                : ProgressListener.NOOP;
        ProgressListener signatureListener = reportProgress
                ? (done, total) -> reportEnrichmentProgress(name,
                        mapPhaseProgress(done, total, ENRICHING_GRAPH_END, STORING_END), last)
                : ProgressListener.NOOP;
        try {
            if (semanticGraphBatch != null) {
                semanticGraphBatch.run(name, luceneStore, embeddingModel, graphListener);
            }
            if (signatureBatch != null) {
                signatureBatch.run(name, luceneStore, signatureListener);
            }
            log.info("Enriched '{}' in {} ms (semantic graph + signatures)",
                    name, System.currentTimeMillis() - start);
            return null;
        } catch (Exception e) {
            // Full stack trace: the status only carries the message, and the failing layer is
            // often deep inside Lucene.
            log.warn("Enrichment for '{}' failed", name, e);
            return "Enrichment failed: " + e.getMessage();
        }
    }

    /**
     * Throttled enrichment progress write: the kNN loop fires the listener ~28,000 times, so the
     * registry is only updated when the percent changed or at most every
     * {@value #ENRICHMENT_PROGRESS_INTERVAL_MS} ms. {@code last} is a two-slot state holder:
     * [last reported percent, last write time (ms)].
     */
    private void reportEnrichmentProgress(String name, int percent, long[] last) {
        long now = System.currentTimeMillis();
        if (percent != last[0] || now - last[1] >= ENRICHMENT_PROGRESS_INTERVAL_MS) {
            registry.setReindexProgress(name, percent);
            last[0] = percent;
            last[1] = now;
        }
    }

    /** Human-readable run kind for the start log (root / retrigger / live update). */
    private static String describeRun(PipelineRun run) {
        if (run.isLiveUpdate()) {
            return "live update";
        }
        return run.work() == null ? "root run" : "retrigger run";
    }

    private void dispatchStart(PipelineRun run) {
        for (PipelineListener listener : listeners) {
            String id = listener.getClass().getName() + "#start";
            if (run.isTriggered(id)) { continue; }
            run.markTriggered(id);   // BEFORE the call: a retrigger scheduled mid-callback inherits this mark (loop breaker)
            try {
                listener.onPipelineStart(this, run.name(), run);
            } catch (Exception e) {
                log.warn("PipelineListener {} failed in onPipelineStart for '{}': {}", id, run.name(), e.toString());
            }
        }
    }

    private void dispatchFinished(PipelineRun run) {
        for (PipelineListener listener : listeners) {
            // Distinct ledger key from onPipelineStart: a listener receives BOTH start and finish in the
            // root run, but neither again in a retrigger run (the loop breaker).
            String id = listener.getClass().getName() + "#finish";
            if (run.isTriggered(id)) { continue; }
            run.markTriggered(id);
            try {
                listener.onPipelineFinished(this, run.name(), run);
            } catch (Exception e) {
                log.warn("PipelineListener {} failed in onPipelineFinished for '{}': {}", id, run.name(), e.toString());
            }
        }
    }

    private boolean isPreEmbedded(ProjectDefinition def) {
        return def.getEmbeddingsFile() != null && !def.getEmbeddingsFile().isBlank();
    }

    /**
     * Standard pipeline with keep-old-index semantics:
     * <ol>
     *   <li>chunking — old index untouched, project stays searchable (READY if it had an index)</li>
     *   <li>embedding via export — old index untouched, embeddings land in a temp file</li>
     *   <li>swap — scoped removeAll + batched import (briefly non-searchable)</li>
     * </ol>
     * Failure semantics: with an intact old index (failure before the swap) the project stays
     * READY (old index in use) and only the reindex status is FAILED; otherwise FAILED.
     *
     * @return true when the run completed successfully (the terminal READY/COMPLETE/100 status is
     * then set centrally by {@link #runPipeline}, gated on whether a retrigger was scheduled);
     * false on a keep-old-index failure (the terminal status is set here, inside the catch).
     */
    private boolean runStandardPipeline(String name, ProjectDefinition def) {
        long runStart = System.currentTimeMillis();   // content-capture time for the live JSONL watermark
        boolean hadIndex = hasIndexedChunks(name);
        boolean swapStarted = false;
        Path embeddedFile = null;
        try {
            // 1. Chunking — old index untouched, project stays searchable
            registry.setStatus(name, hadIndex ? ProjectStatus.READY : ProjectStatus.CHUNKING, null);
            registry.setReindexStatus(name, ReindexStatus.CHUNKING);
            registry.setReindexProgress(name, 0);
            log.info("Chunking '{}' started (rootDir={})", name, def.getRootDir());
            chunkProcess.executeForProject(def);
            log.info("Chunking '{}' finished", name);
            registry.setReindexProgress(name, CHUNKING_END);

            // 2. Embedding via export — old index untouched; granular progress within the 10-80 band
            registry.setReindexStatus(name, ReindexStatus.EMBEDDING);
            registry.setReindexProgress(name, CHUNKING_END);
            if (!hadIndex) {
                registry.setStatus(name, ProjectStatus.EMBEDDING, null);   // no old index -> not searchable anyway
            }
            embeddedFile = Files.createTempFile("prjxp-" + name + "-", "-embedded.jsonl");
            log.info("Embedding '{}' started (output={})", name, embeddedFile);
            exportService.exportForProject(def, embeddedFile,
                    (done, total) -> registry.setReindexProgress(name, mapPhaseProgress(done, total, CHUNKING_END, EMBEDDING_END)));

            // 3. Swap: old index gone, new embeddings in (brief offline window); granular progress within the 80-100 band
            swapStarted = true;
            registry.setReindexStatus(name, ReindexStatus.IMPORTING);
            registry.setReindexProgress(name, EMBEDDING_END);
            if (hadIndex) {
                registry.setStatus(name, ProjectStatus.EMBEDDING, null);   // briefly non-searchable
            }
            log.info("Importing '{}' into the Lucene index started", name);
            luceneStore.removeAll(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name));
            importEmbeddedFile(name, def, embeddedFile.toString(),
                    (done, total) -> registry.setReindexProgress(name, mapPhaseProgress(done, total, EMBEDDING_END, STORING_END)));

            // 4. Single-source rule: rewrite the live JSONL for LIVE projects (no-op for SNAPSHOT) so the
            // scanner's watermark matches the freshly swapped index.
            publishLiveJsonlFromFile(name, embeddedFile, runStart);
            publishLiveSourceState(name);

            // 5. Done — the terminal READY/COMPLETE/100 status is set centrally by runPipeline
            // (gated on whether a listener scheduled a retrigger, so the chain can continue).
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            log.error("Pipeline failed for project '{}': {}", name, e.toString());
            registry.setReindexStatus(name, ReindexStatus.FAILED);
            if (hadIndex && !swapStarted) {
                registry.setStatus(name, ProjectStatus.READY,
                        "Reindex failed (" + e.getMessage() + ") — old index still in use");
            } else {
                registry.setStatus(name, ProjectStatus.FAILED, String.valueOf(e.getMessage()));
            }
            return false;
        } finally {
            if (embeddedFile != null) {
                try {
                    Files.deleteIfExists(embeddedFile);
                } catch (IOException ignored) {
                    // best effort — the file is in the system temp dir
                }
            }
        }
    }

    /**
     * Pipeline for pre-embedded projects: validate embedding compatibility, then swap.
     * Skips chunking entirely since the embeddings are pre-computed externally.
     * Same keep-old-index semantics as the standard pipeline.
     *
     * @return true when the run completed successfully (terminal status set centrally by
     * {@link #runPipeline}); false on a keep-old-index failure (terminal status set here).
     */
    private boolean runPreEmbeddedPipeline(String name, ProjectDefinition def) {
        boolean hadIndex = hasIndexedChunks(name);
        boolean swapStarted = false;
        try {
            String embeddingsPath = def.resolvedEmbeddingsFile();
            if (embeddingsPath == null) {
                throw new IllegalStateException("Pre-embedded project '" + name + "' has no resolved embeddingsFile");
            }

            // Compatibility check: compare imported vectors against locally computed ones
            // (no granular progress — the check samples a handful of vectors)
            registry.setReindexStatus(name, ReindexStatus.EMBEDDING);
            registry.setReindexProgress(name, 50);
            if (!hadIndex) {
                registry.setStatus(name, ProjectStatus.EMBEDDING, null);   // no old index -> not searchable anyway
            }
            List<EmbeddedChunkRecord> samples = readFirstN(embeddingsPath, hubProps.getCompatibilitySampleSize());
            if (samples.isEmpty()) {
                throw new IllegalStateException("No valid embedded chunk records found in " + embeddingsPath);
            }
            CheckReport report = compatibilityChecker.check(
                    samples, compatibilityModelOf(def),
                    hubProps.getCompatibilitySampleSize(),
                    hubProps.getCompatibilityThresholdHigh(),
                    hubProps.getCompatibilityThresholdLow()
            );

            if (report.verdict() == Verdict.INCOMPATIBLE) {
                String msg = "Embedding model incompatible: avg cosine=" + String.format("%.4f", report.avgCosine())
                        + " (threshold: " + hubProps.getCompatibilityThresholdLow() + "). "
                        + "The imported embeddings were likely generated with a different model or incompatible hardware. "
                        + "Re-embed using the local model (tibed --mode store) or adjust thresholds in prjxp.hub.compatibility.*";
                log.error("Pre-embedded import blocked for project '{}': {}", name, msg);
                registry.setReindexStatus(name, ReindexStatus.FAILED);
                registry.setStatus(name, hadIndex ? ProjectStatus.READY : ProjectStatus.FAILED, msg);
                return false;   // do not proceed with import; signal failure to runPipeline (no finish dispatch)
            }

            if (report.verdict() == Verdict.PARTIALLY_COMPATIBLE) {
                log.warn("Pre-embedded import for project '{}' with PARTIAL compatibility (avg cosine={}). "
                                + "Cross-platform rounding differences detected — search quality may be slightly degraded.",
                        name, String.format("%.4f", report.avgCosine()));
            }

            // Swap: old index gone, pre-embedded vectors in (brief offline window); granular progress within the 80-100 band
            swapStarted = true;
            registry.setReindexStatus(name, ReindexStatus.IMPORTING);
            registry.setReindexProgress(name, EMBEDDING_END);
            if (hadIndex) {
                registry.setStatus(name, ProjectStatus.EMBEDDING, null);   // briefly non-searchable
            }
            luceneStore.removeAll(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name));
            importEmbeddedFile(name, def, embeddingsPath,
                    (done, total) -> registry.setReindexProgress(name, mapPhaseProgress(done, total, EMBEDDING_END, STORING_END)));

            // Single-source rule: rewrite the live JSONL for LIVE projects (no-op for SNAPSHOT).
            publishLiveJsonlFromFile(name, Path.of(embeddingsPath), System.currentTimeMillis());
            publishLiveSourceState(name);

            // Done — the terminal READY/COMPLETE/100 status is set centrally by runPipeline.
            return true;
        } catch (Exception e) {
            e.printStackTrace();
            log.error("Pipeline failed for project '{}': {}", name, e.toString());
            registry.setReindexStatus(name, ReindexStatus.FAILED);
            if (hadIndex && !swapStarted) {
                registry.setStatus(name, ProjectStatus.READY,
                        "Reindex failed (" + e.getMessage() + ") — old index still in use");
            } else {
                registry.setStatus(name, ProjectStatus.FAILED, String.valueOf(e.getMessage()));
            }
            return false;
        }
    }

    /**
     * Two-phase live update. Re-verifies the file sets at execution (files may have moved since
     * the scheduler's scan). Phase 1: chunk + embed the toEmbed files in memory -> .tmp JSONL
     * (generatedAt = run start). Phase 2: read .tmp, scoped removeAll (toEmbed + toDelete),
     * addAllBatched (1 commit), then atomically rename .tmp -> final. On failure the .tmp is
     * discarded and the old index + old JSONL are kept (the run re-throws -> runPipeline keeps
     * the project READY and the scheduler retries next cycle).
     */
    private void runLiveUpdate(String name, ProjectDefinition def) throws Exception {
        log.info("Live update for '{}' started (scanning changed files)", name);
        ProjectEntry entry = registry.entry(name).orElseThrow(
                () -> new IllegalStateException("Unknown project " + name));
        if (embeddingResolver != null) {
            // Never mix two vector spaces inside one project: if the index was built with another
            // model, the incremental update must wait for a full reindex.
            String configured = embeddingResolver.profileOf(def).modelName();
            String indexed = registry.indexedModelOf(name);
            if (indexed != null && !indexed.equals(configured)) {
                String warning = "Index was built with embedding model '" + indexed
                        + "' but the project is configured for '" + configured
                        + "' — a full reindex is required before live updates can run";
                log.error("Live update for '{}' skipped: {}", name, warning);
                registry.setStatus(name, ProjectStatus.READY, warning);
                return;
            }
        }
        LiveUpdateScanner.ScanResult scan = scanner.scan(entry);   // re-verify at execution
        if (scan.isEmpty()) {
            log.info("Live update for '{}': no changes on re-scan — nothing to do", name);
            return;   // success no-op
        }
        long generatedAt = System.currentTimeMillis();   // content-capture time = run start
        Path finalPath = scanner.liveJsonlPath(entry);
        Path tmp = finalPath.resolveSibling(entry.getName() + ".live-embedded.jsonl.tmp");
        boolean hadSourceState = scanner.hasSourceState(entry);
        int imported = 0;
        try {
            if (finalPath.getParent() != null) {
                Files.createDirectories(finalPath.getParent());
            }
            // ---- Phase 1 (streaming): chunk + embed file batches, append records to .tmp ----
            // A first scan can cover hundreds of thousands of files / millions of chunks: never
            // materialize all files, chunks or records in memory. Each batch is chunked, embedded
            // and written to disk before the next batch is read.
            Path root = Path.of(def.getRootDir()).toAbsolutePath().normalize();
            int fileBatchSize = Math.max(1, def.getTibedBatchSize());
            int embedBatchSize = Math.max(1, def.getTibedBatchSize());
            int totalFiles = scan.toEmbed().size();
            int processedFiles = 0;
            entry.setLiveUpdateProgress(0);
            try (var writer = Files.newBufferedWriter(tmp)) {
                List<Path> fileBatch = new ArrayList<>(Math.min(fileBatchSize, Math.max(1, totalFiles)));
                Iterator<String> it = scan.toEmbed().iterator();
                while (it.hasNext()) {
                    String relFile = it.next();
                    Path file = root.resolve(relFile).normalize();
                    if (Files.isRegularFile(file)) {
                        fileBatch.add(file);
                    }
                    processedFiles++;
                    if (fileBatch.size() >= fileBatchSize || !it.hasNext()) {
                        if (!fileBatch.isEmpty()) {
                            importChunksOfFiles(writer, tmp, name, def, fileBatch, embedBatchSize, generatedAt);
                            fileBatch.clear();
                        }
                        entry.setLiveUpdateProgress(mapPhaseProgress(processedFiles, totalFiles, 0, EMBEDDING_END));
                    }
                }
            }
            entry.setLiveUpdateProgress(EMBEDDING_END);   // embedding done — the storing band begins

            // ---- Phase 2 (streaming): .tmp -> update index in batches -> rename ----
            if (!scan.toEmbed().isEmpty()) {
                luceneStore.removeAll(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name)
                        .and(new IsIn(PxChunk.PXCHUNK_FILE, scan.toEmbed())));
            }
            if (!scan.toDelete().isEmpty()) {
                luceneStore.removeAll(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name)
                        .and(new IsIn(PxChunk.PXCHUNK_FILE, scan.toDelete())));
            }
            int totalRecords = countNonBlankLines(tmp);
            int batchSize = Math.max(1, def.getTibedBatchSize());
            try (Stream<String> lines = Files.lines(tmp)) {
                Iterator<String> lineIt = lines.iterator();
                List<EmbeddedChunkRecord> batch = new ArrayList<>(batchSize);
                while (lineIt.hasNext()) {
                    String line = lineIt.next();
                    if (line.isBlank()) {
                        continue;
                    }
                    try {
                        batch.add(objMapper.readValue(line, EmbeddedChunkRecord.class));
                    } catch (Exception e) {
                        log.warn("Skipping unparseable line in {}: {}", tmp, e.getMessage());
                    }
                    if (batch.size() >= batchSize) {
                        imported += importLiveBatch(name, batch);
                        batch.clear();
                        entry.setLiveUpdateProgress(mapPhaseProgress(imported, totalRecords, EMBEDDING_END, STORING_END));
                    }
                }
                if (!batch.isEmpty()) {
                    imported += importLiveBatch(name, batch);
                    entry.setLiveUpdateProgress(mapPhaseProgress(imported, totalRecords, EMBEDDING_END, STORING_END));
                }
            }
            Files.move(tmp, finalPath, StandardCopyOption.REPLACE_EXISTING);   // atomic publish
            // Persist the source view captured by the re-scan at run start. Capturing again here
            // would acknowledge edits made while embedding and silently lose their follow-up update.
            scanner.publishSourceState(entry, scan.sourceState());
            entry.setLiveUpdateProgress(STORING_END);   // done
            log.info("Live update for '{}': embedded {} chunk(s), deleted {} file(s)",
                    name, imported, scan.toDelete().size());
        } catch (Exception e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            if (!hadSourceState) {
                // First-scan safety net: persist the already-indexed baseline even on failure,
                // excluding the pending files, so a retry does not re-embed the whole project.
                try {
                    Map<String, LiveUpdateScanner.FileState> baseline = new HashMap<>(scan.sourceState());
                    scan.toEmbed().forEach(baseline::remove);
                    scanner.publishSourceState(entry, baseline);
                } catch (Exception stateError) {
                    log.warn("Could not persist live source baseline for '{}': {}", name, stateError.toString());
                }
            }
            throw e;   // runPipeline catches -> keeps old index, READY, retry with backoff
        }
    }

    /** Chunks one batch of files, embeds each batch and appends the records to the open JSONL writer. */
    private void importChunksOfFiles(java.io.BufferedWriter writer, Path tmp, String name,
                                     ProjectDefinition def, List<Path> fileBatch, int embedBatchSize,
                                     long generatedAt) throws IOException {
        List<PxChunk> chunks = chunkProcess.executeForFiles(def, List.copyOf(fileBatch));
        for (PxChunk chunk : chunks) {
            chunk.setProject(name);   // stamp (multi-project store separation)
        }
        for (int i = 0; i < chunks.size(); i += embedBatchSize) {
            List<PxChunk> batch = chunks.subList(i, Math.min(i + embedBatchSize, chunks.size()));
            for (EmbeddedChunkRecord record : embedder.embed(batch, def)) {
                writeJsonlRecord(writer, tmp, withGeneratedAt(record, generatedAt));
            }
        }
    }

    /** Imports one JSONL batch of live-update records into the index; returns the written count. */
    private int importLiveBatch(String projectName, List<EmbeddedChunkRecord> batch) {
        List<EmbeddedChunkRecord> withVector = batch.stream().filter(this::hasVector).toList();
        if (withVector.isEmpty()) {
            return 0;
        }
        List<Embedding> embeddings = new ArrayList<>(withVector.size());
        List<TextSegment> segments = new ArrayList<>(withVector.size());
        for (EmbeddedChunkRecord record : withVector) {
            embeddings.add(Embedding.from(record.vector()));
            PxChunk chunk = record.toPxChunk();
            chunk.setProject(projectName);
            segments.add(de.spraener.prjxp.tibed.PxChunk2TextSegmentConverter.convert(chunk));
        }
        luceneStore.addAllBatched(embeddings, segments);
        return withVector.size();
    }

    /** Counts non-blank lines in a JSONL file (progress denominator only). */
    private int countNonBlankLines(Path path) throws IOException {
        int total = 0;
        try (Stream<String> lines = Files.lines(path)) {
            for (Iterator<String> it = lines.iterator(); it.hasNext(); ) {
                if (!it.next().isBlank()) {
                    total++;
                }
            }
        }
        return total;
    }

    /**
     * Single-source rule: rewrites the project's {@code live-embedded.jsonl} from the given
     * records, stamping {@code generatedAt}. No-op for SNAPSHOT projects or unknown names.
     * Called after ANY path that writes source chunks into a LIVE project (full reindex,
     * pre-embedded pipeline, importEmbeddings) so the scanner's watermark matches the index.
     * Failures are logged, not thrown (the index is already updated).
     */
    public void publishLiveJsonl(String name, List<EmbeddedChunkRecord> records, long generatedAt) {
        ProjectEntry entry = registry.entry(name).orElse(null);
        if (entry == null || entry.getKind() != ProjectEntry.Kind.LIVE) {
            return;   // SNAPSHOT / unknown — no live JSONL
        }
        try {
            Path target = scanner.liveJsonlPath(entry);
            List<EmbeddedChunkRecord> stamped = records.stream()
                    .map(r -> withGeneratedAt(r, generatedAt))
                    .toList();
            writeJsonl(target, stamped);
            log.info("Published live JSONL for '{}' ({} records, generatedAt={})", name, stamped.size(), generatedAt);
        } catch (IOException e) {
            log.warn("Could not rewrite live JSONL for '{}': {}", name, e.toString());
        }
    }

    /**
     * Streaming single-source rule for paths that already wrote a complete embeddings JSONL to
     * disk (full reindex, pre-embedded import): stamps every record with {@code generatedAt}
     * and atomically replaces the live JSONL without materializing the whole project in memory.
     * No-op for SNAPSHOT projects or unknown names.
     */
    public void publishLiveJsonlFromFile(String name, Path source, long generatedAt) {
        ProjectEntry entry = registry.entry(name).orElse(null);
        if (entry == null || entry.getKind() != ProjectEntry.Kind.LIVE) {
            return;   // SNAPSHOT / unknown — no live JSONL
        }
        Path target = scanner.liveJsonlPath(entry);
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        int written = 0;
        try {
            if (target.getParent() != null) {
                Files.createDirectories(target.getParent());
            }
            try (var writer = Files.newBufferedWriter(tmp);
                 var lines = Files.lines(source)) {
                Iterator<String> it = lines.iterator();
                while (it.hasNext()) {
                    String line = it.next();
                    if (line.isBlank()) {
                        continue;
                    }
                    EmbeddedChunkRecord record;
                    try {
                        record = objMapper.readValue(line, EmbeddedChunkRecord.class);
                    } catch (Exception e) {
                        log.warn("Skipping unparseable line in {}: {}", source, e.getMessage());
                        continue;
                    }
                    writeJsonlRecord(writer, tmp, withGeneratedAt(record, generatedAt));
                    written++;
                }
            }
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            log.info("Published live JSONL for '{}' ({} records, generatedAt={})", name, written, generatedAt);
        } catch (IOException e) {
            try { Files.deleteIfExists(tmp); } catch (IOException ignored) { }
            log.warn("Could not rewrite live JSONL for '{}': {}", name, e.toString());
        }
    }

    /** Publishes the complete current source view after a successful full LIVE-project swap. */
    private void publishLiveSourceState(String name) throws IOException {
        ProjectEntry entry = registry.entry(name).orElse(null);
        if (entry != null && entry.getKind() == ProjectEntry.Kind.LIVE) {
            scanner.publishSourceState(entry, scanner.captureSourceState(entry));
        }
    }

    /** Copies the record with the run's {@code generatedAt} watermark (content-capture time). */
    private EmbeddedChunkRecord withGeneratedAt(EmbeddedChunkRecord r, long generatedAt) {
        return new EmbeddedChunkRecord(r.id(), r.mimeType(), r.file(), r.parent(), r.part(), r.total(),
                r.fromLine(), r.toLine(), r.size(), r.overlap(), r.metadata(), r.content(),
                r.vector(), r.embeddingPrefix(), r.project(), generatedAt);
    }

    /**
     * Writes records as JSONL (one per line), creating parent directories as needed.
     * Every line is validated before it reaches the writer: a string containing an unpaired
     * surrogate cannot be encoded as UTF-8 and, worse, a failed flush leaves the underlying
     * {@link java.io.BufferedWriter} unusable — poisoning every following record. Skipping the
     * offending record before the write keeps the rest of the file intact.
     */
    private void writeJsonl(Path path, List<EmbeddedChunkRecord> records) throws IOException {
        if (path.getParent() != null) { Files.createDirectories(path.getParent()); }
        try (var w = Files.newBufferedWriter(path)) {
            for (EmbeddedChunkRecord r : records) {
                writeJsonlRecord(w, path, r);
            }
        }
    }

    /** Writes one record as a validated JSONL line; skips unserializable/unpaired-surrogate records. */
    private void writeJsonlRecord(java.io.BufferedWriter w, Path path, EmbeddedChunkRecord r) throws IOException {
        String line;
        try {
            line = objMapper.writeValueAsString(r);
        } catch (Exception e) {
            log.warn("Skipping unserializable record {} for {}: {}", r.id(), path, e.getMessage());
            return;
        }
        if (!canEncodeUtf8(line)) {
            log.warn("Skipping unwriteable record {} for {}: content contains an unpaired surrogate",
                    r.id(), path);
            return;
        }
        w.write(line);
        w.write('\n');
    }

    /** True when {@code chars} can be encoded as UTF-8 (i.e. contains no unpaired surrogates). */
    private static boolean canEncodeUtf8(CharSequence chars) {
        return StandardCharsets.UTF_8.newEncoder().canEncode(chars);
    }

    /**
     * Imports EmbeddedChunkRecord JSONL into the shared Lucene index (batched).
     * The caller performs the scoped reset (removeAll) before calling this. The progress
     * callback is invoked after each batch with (importedSoFar, totalLines).
     */
    private void importEmbeddedFile(String name, ProjectDefinition def, String jsonlPath, BiConsumer<Integer, Integer> progress) {
        // Pass 1: count the scope and choose the preferred file per store identity. Chunk ids
        // are not unique across source roots (the same FQN in two test fixtures), so the
        // embedded file can contain duplicates. A per-batch filter would miss duplicates that
        // straddle a batch boundary; the identity map covers the whole file.
        Map<String, String> preferredFile = new HashMap<>();
        int total = 0;
        try (Stream<String> counting = Files.lines(Path.of(jsonlPath))) {
            for (String line : (Iterable<String>) counting::iterator) {
                if (line.isBlank()) {
                    continue;
                }
                total++;
                rememberPreferredFile(name, line, preferredFile);
            }
        } catch (IOException e) {
            throw new RuntimeException("Failed to read embeddings file " + jsonlPath, e);
        }

        final int scope = total;
        try (Stream<String> lines = Files.lines(Path.of(jsonlPath))) {
            List<EmbeddedChunkRecord> batch = new ArrayList<>();
            int batchSize = Math.max(1, def.getTibedBatchSize());
            AtomicInteger imported = new AtomicInteger();
            Set<String> written = new HashSet<>();   // same-file duplicates: first occurrence wins

            lines.map(line -> {
                try {
                    return objMapper.readValue(line, EmbeddedChunkRecord.class);
                } catch (Exception e) {
                    log.warn("Skipping unparseable line in {}: {}", jsonlPath, e.getMessage());
                    return null;
                }
            }).filter(record -> record != null && hasVector(record))
                    .filter(record -> isPreferred(name, record, preferredFile, written))
                    .forEach(record -> {
                        batch.add(record);
                        if (batch.size() >= batchSize) {
                            imported.addAndGet(flushBatch(name, batch));
                            reportProgress(progress, imported.get(), scope);
                            batch.clear();
                        }
                    });

            // Flush remaining
            if (!batch.isEmpty()) {
                imported.addAndGet(flushBatch(name, batch));
                reportProgress(progress, imported.get(), scope);
            }

            log.info("Imported embedded chunks for project '{}' from {}", name, jsonlPath);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read embeddings file " + jsonlPath, e);
        }
    }

    /** Reads id/part/file of one JSONL line and keeps the preferred file for its identity. */
    private void rememberPreferredFile(String projectName, String line, Map<String, String> preferredFile) {
        try {
            JsonNode node = objMapper.readTree(line);
            String id = node.path("id").asText(null);
            if (id == null) {
                return;
            }
            String identity = projectName + '/' + id + '/' + node.path("part").asInt(0);
            String file = node.path("file").asText(null);
            String current = preferredFile.get(identity);
            if (current == null || ChunkPathPreference.prefer(file, current)) {
                preferredFile.put(identity, file);
            }
        } catch (Exception e) {
            log.warn("Skipping unparseable line while indexing chunk identities: {}", e.getMessage());
        }
    }

    /** True when this record is the one to import for its identity. */
    private boolean isPreferred(String projectName, EmbeddedChunkRecord record,
                               Map<String, String> preferredFile, Set<String> written) {
        String identity = storeIdentity(projectName, record);
        String preferred = preferredFile.get(identity);
        if (preferred != null && !preferred.equals(record.file())) {
            log.warn("Dropping duplicate chunk identity {} from {} (keeping {})",
                    identity, record.file(), preferred);
            return false;
        }
        if (!written.add(identity)) {
            log.warn("Dropping duplicate chunk identity {} from {}", identity, record.file());
            return false;
        }
        return true;
    }

    /** Invokes the progress callback, clamping done to total; no-op when the scope is unknown (total <= 0). */
    private void reportProgress(BiConsumer<Integer, Integer> progress, int done, int total) {
        if (total > 0) {
            progress.accept(Math.min(done, total), total);
        }
    }

    /**
     * A failed live update must not be retried on the next 30 s scheduler tick: without this
     * backoff a long-running failing update (e.g. embedding service down) would loop forever
     * because its scan is immediately due again.
     */
    private void backOffFailedLiveUpdate(ProjectEntry entry) {
        long base = Math.max(1, hubProps.getLiveUpdateBaseIntervalMs());
        long max = Math.max(base, hubProps.getLiveUpdateMaxIntervalMs());
        long current = entry.getCurrentIntervalMs() > 0 ? entry.getCurrentIntervalMs() : base;
        long backoff = Math.min(max, Math.max(base, current) * 2);
        entry.setCurrentIntervalMs(backoff);
        entry.setNextScanAt(System.currentTimeMillis() + backoff);
    }

    /** Maps a phase-local (done, total) pair onto the global 0-100 scale between phaseStart and phaseEnd. */
    private int mapPhaseProgress(int done, int total, int phaseStart, int phaseEnd) {
        if (total <= 0) {
            return phaseEnd;   // unknown or empty scope: jump to the phase end
        }
        return phaseStart + (int) ((long) (phaseEnd - phaseStart) * Math.min(done, total) / total);
    }

    /** Imports one batch; returns the number of chunks actually written to the store. */
    private int flushBatch(String projectName, List<EmbeddedChunkRecord> batch) {
        List<EmbeddedChunkRecord> toImport = batch;

        if (toImport.isEmpty()) {
            log.debug("Skipping batch of {} chunks (already in store)", batch.size());
            return 0;
        }

        List<Embedding> embeddings = toImport.stream()
                .map(record -> Embedding.from(record.vector()))
                .toList();

        List<TextSegment> segments = toImport.stream()
                .map(record -> {
                    PxChunk chunk = record.toPxChunk();
                    chunk.setProject(projectName);   // stamp (multi-project store separation)
                    return de.spraener.prjxp.tibed.PxChunk2TextSegmentConverter.convert(chunk);
                })
                .toList();

        luceneStore.addAllBatched(embeddings, segments);
        log.info("Imported {}/{} chunks for project '{}'", toImport.size(), batch.size(), projectName);
        return toImport.size();
    }

    /** Store identity of a record: the Lucene document is keyed by (project, id, part). */
    private static String storeIdentity(String projectName, EmbeddedChunkRecord record) {
        return projectName + '/' + record.id() + '/' + record.part();
    }

    private boolean hasVector(EmbeddedChunkRecord record) {
        return record.vector() != null && record.vector().length > 0;
    }

    private List<EmbeddedChunkRecord> readFirstN(String jsonlPath, int n) {
        List<EmbeddedChunkRecord> result = new ArrayList<>();
        try (var lines = Files.lines(Path.of(jsonlPath))) {
            lines.map(line -> {
                try {
                    return objMapper.readValue(line, EmbeddedChunkRecord.class);
                } catch (Exception e) {
                    return null;
                }
            }).filter(r -> r != null && hasVector(r))
                    .limit(n)
                    .forEach(result::add);
        } catch (IOException e) {
            log.warn("Could not read embeddings file {} for compatibility check: {}", jsonlPath, e.getMessage());
        }
        return result;
    }

    private void wipeIfDeregistered(String name) {
        if (registry.entry(name).isEmpty()) {
            log.warn("Project '{}' was deregistered mid-pipeline — wiping its chunks from the shared index", name);
            luceneStore.removeAll(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name));   // scoped (shared index!)
        }
    }

    private boolean hasIndexedChunks(String name) {
        return luceneStore.hasMatch(new IsEqualTo(PxChunk.PXCHUNK_PROJECT, name));
    }

    /** On startup: sync the registry with both roots (snapshots + live), then mark indexed projects READY or re-run them.
     * Pre-embedded projects require a {@value ProjectConfigFileParser#READY_MARKER_FILE_NAME} marker before being enqueued. */
    @EventListener(ApplicationReadyEvent.class)
    public void selfHeal() {
        for (String name : registry.discoverProjects()) {
            if (hasIndexedChunks(name)) {
                registry.setStatus(name, ProjectStatus.READY, null);   // index already has this project's chunks
            } else if (isPreEmbeddedAtStartup(name)) {
                log.info("Pre-embedded project '{}' missing .ready marker at startup — skipping until ready", name);
                // do not enqueue; the poller will pick it up once .ready appears
            } else {
                enqueue(name);   // nothing/partial in index -> full pipeline
            }
        }
    }

    private boolean isPreEmbeddedAtStartup(String name) {
        ProjectDefinition def = registry.definitionOf(name);
        if (def == null || !isPreEmbedded(def)) {
            return false;
        }
        // Check for .ready marker in the project's root directory
        var entry = registry.entry(name);
        if (entry.isEmpty()) {
            return false;
        }
        Path rootDir = entry.get().getRootDir();
        return !Files.exists(rootDir.resolve(ProjectConfigFileParser.READY_MARKER_FILE_NAME));
    }
}
