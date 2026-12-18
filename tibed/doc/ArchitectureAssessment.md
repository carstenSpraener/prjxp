# Software Architecture Assessment: TiBed – PrjXP Text Embedding & Enrichment Pipeline

## 1. Executive Summary

TiBed is a Spring Boot CLI application within the **prjxp** ecosystem that orchestrates a multi-stage text-embedding pipeline: ingesting code/documentation chunks (JSONL), computing vector embeddings via LangChain4J, persisting them into a Lucene-based vector store, and enriching the index with semantic-graph clusters (Leiden) and TF-IDF signatures. It supports three operational modes (store, export, import) and integrates with a "hub" application for in-process pipeline execution.

**Key Strengths:**
- Clean layered architecture with well-defined responsibilities per component.
- Strong use of Java records, interfaces, and Spring DI for decoupling.
- Thoughtful performance engineering (bandwidth-aware parallelism, placeholder vectors for FULLTEXT).
- Defensive programming with clear failure semantics (enrichment skipped on ingestion failure).

**Most Critical Risks:**
- **Tight coupling to `LuceneEmbeddingStore`** via repeated `instanceof` checks across services, undermining the `EmbeddingStore<TextSegment>` abstraction.
- **Coarse-grained synchronization** (`synchronized (storeSupplier)`) on a Spring-managed singleton, creating a global write bottleneck and a subtle concurrency hazard.
- **Silent failure in import path**: `EmbeddingImportService` swallows all exceptions per-batch, risking a partially-imported index with no operator visibility.
- **No retry/circuit-breaker** around the external embedding API, making the pipeline fragile to transient provider outages.

---

## 2. Architectural Style & Patterns

| Pattern | Where Applied | Assessment |
|---|---|---|
| **Layered (Spring-Boot-Idiomatic)** | CLI → Service → Infrastructure (store, embedder, signer) | Well-structured; clear dependency direction. |
| **Pipeline / Batch Processing** | `EmbeddingService.executeForProject` → ingestion → `runEnrichment` (semantic graph → signatures) | Logical, sequential stages with a gate (`ingestionSucceeded`). |
| **Strategy** | `EmbeddingExecutor` interface with `LangChain4JEmbedderImpl` as `@Primary` | Good extensibility point for alternative embedding providers. |
| **Supplier / Factory** | `EmbeddingStoreSupplier` (returns shared bean or creates a new store) | Pragmatic, but the "create your own" fallback path is a latent multi-writer risk. |
| **Event-Driven (Spring Events)** | `CliArgsParsingEvent` → `CliArgsParser` | Decouples CLI parsing from the application bootstrap. |
| **Value Objects (Records)** | `SemanticEdge`, `EdgeConfig`, `CheckReport`, `Neighbor` | Immutable, self-documenting data carriers. |
| **Adapter / Converter** | `PxChunk2TextSegmentConverter` | Thin, static, single-responsibility mapping between domain and LangChain4J types. |
| **Sidecar / Enrichment** | `AstNeighboursLoader` + `AstNeighboursMerger` | Clean separation: load once, merge per-chunk; non-fatal on absence. |
| **Guard / Gate** | `ingestionSucceeded` AtomicBoolean gating enrichment | Prevents enriching a broken index. |

**Component Decoupling:**
- The `EmbeddingExecutor` interface is the primary extension seam. However, `EmbeddingService` also directly depends on `StoreIdChecker`, `SemanticGraphBatch`, `SignatureBatch`, `AstNeighboursLoader`, and `EmbeddingStoreSupplier`—a **fan-out of 11 constructor-injected dependencies** that makes the orchestrator a "god service" in practice.
- `SemanticGraphBatch` and `SignatureBatch` are well-isolated: each receives a `LuceneEmbeddingStore` and a project name, performs its computation, and writes back via `upsertAll`. They do not depend on each other.
- The `EmbeddingStore<TextSegment>` (LangChain4J) abstraction is the intended boundary, but it is **leaked** in multiple places (see §5).

---

## 3. Quality Attribute Evaluation

### Maintainability & Readability

**Positive:**
- Consistent naming: `EmbeddingService`, `EmbeddingExportService`, `EmbeddingImportService`, `SignatureBatch`, `SemanticGraphBatch`—the suffixes communicate role.
- Javadoc is present and meaningful on most public methods (e.g., `SemanticEdgeBuilder.searchTopK` documents the bandwidth-bound scaling rationale with measured numbers).
- Records (`SemanticEdge`, `EdgeConfig`, `CheckReport`) are concise and self-documenting.
- `@RequiredArgsConstructor` + `final` fields enforce immutability of dependencies.

**Negative:**
- `EmbeddingService` is **~150 lines** of orchestration logic mixing JSONL parsing, project stamping, AST-merging, deduplication, embedding, and enrichment dispatch. It violates the Single Responsibility Principle.
- The `firstNonBlank(String...)` utility is **duplicated** in both `EmbeddingExportService` and `EmbeddingImportService`.
- `EmbeddingExportService` has three overloads of `export(...)` with subtly different signatures (with/without `total`, with/without `progress` callback), increasing cognitive load.
- Mixed logging frameworks: most classes use `@Log` (JUL), but `EmbeddingCompatibilityChecker` uses SLF4J directly. In a Spring Boot app, SLF4J is the standard; the inconsistency is a minor but real maintenance friction.
- The `synchronized (storeSupplier)` in `LangChain4JEmbedderImpl` is a **non-obvious concurrency control** that a future maintainer may not understand or may inadvertently remove.

### Extensibility

**Positive:**
- `EmbeddingExecutor` is a clean strategy interface. Adding a new LLM provider (e.g., OpenAI, local ONNX) requires a new `@Service` implementation; the `@Primary` annotation on `LangChain4JEmbedderImpl` makes the default explicit.
- `EdgeConfig` is a record with a backward-compatible constructor—adding a new tunable is a one-line change.
- `EmbeddingCompatibilityChecker` is a standalone, stateless component that can be plugged into the import path independently.
- The `EmbeddingStoreSupplier` uses `ObjectProvider<LuceneEmbeddingStore>` (lazy, optional), allowing the hub to inject a shared store without forcing a hard dependency.

**Negative:**
- **`LuceneEmbeddingStore` is hard-coded** in `SignatureBatch`, `SemanticGraphBatch`, `SemanticEdgeBuilder`, `EmbeddingService`, `EmbeddingImportService`, and `StoreIdChecker`. Replacing Lucene with a different vector store (e.g., Qdrant, pgvector) requires touching **every** one of these classes. The `EmbeddingStore<TextSegment>` interface is the correct abstraction, but the code bypasses it via `instanceof` and direct method calls (`readAllVectors`, `searchKnn`, `hasMatch`, `upsertAll`).
- `EmbeddingStoreSupplier.getStore(String name)` accepts a name but **ignores it** when a shared bean is present. The method signature implies per-name stores, but the implementation is a singleton. This is a misleading contract.
- The `EmbeddingExecutor` interface's `embed()` default method throws `UnsupportedOperationException`. This is a **fragile contract**: a new executor that only supports `execute()` will silently break `EmbeddingExportService` at runtime rather than at compile time.

### Robustness & Error Handling

**Positive:**
- `AstNeighboursLoader` treats a missing/unreadable sidecar as non-fatal (returns `Map.of()`), which is correct for an optional enrichment.
- `EmbeddingCompatibilityChecker` handles null vectors, zero-length vectors, and dimension mismatches explicitly.
- `EmbeddingService` uses an `AtomicBoolean` gate to prevent enrichment on a broken index.
- `SemanticEdgeBuilder` properly handles `InterruptedException` (re-sets the interrupt flag) and wraps `ExecutionException` causes.
- `EmbeddingImportService.fromJSONL` returns `null` on parse failure; the stream filters it out.

**Negative:**
- **`EmbeddingImportService.execute()`** catches the outer `Exception` and only logs it. If the JSONL stream fails mid-way, the method returns normally, and the caller (`TiBedCliApp`'s `CommandLineRunner`) has no way to know the import was incomplete. There is no exit-code propagation, no partial-state indicator, and no rollback.
- **`EmbeddingExportService.execute()`** similarly swallows the top-level exception. The `exportForProject` variant rethrows as `RuntimeException`, but the CLI `execute()` path does not.
- `EmbeddingService.embedChunk` catches all exceptions per-batch and returns `false`. If the embedding API is down, **every** batch will fail, the method will log N error messages, set `ingestionSucceeded = false`, and then skip enrichment. There is no **circuit breaker** or **early abort**—the pipeline will attempt to call the dead API for every remaining batch.
- `StoreIdChecker.containsChunk` creates a **dummy zero-vector** for non-Lucene stores to perform a filtered search. This is a workaround that will break if the underlying store rejects zero vectors or if the filter semantics differ.
- `CliArgsParser.parse()` calls `System.exit(0)` on parse failure, which **kills the Spring context** without allowing `DisposableBean.destroy()` callbacks to run cleanly.

### Performance & Resource Efficiency

**Positive:**
- `SemanticEdgeBuilder` documents and implements a **bandwidth-aware parallelism cap** (`AUTO_PARALLELISM_CAP = 4`) with measured benchmarks (M5 Max: 1→85 s, 4→61 s, 8→135 s). This is a well-reasoned, data-driven design decision.
- `LangChain4JEmbedderImpl` uses `embeddingModel.embedAll(...)` for batch API calls, minimizing round-trips.
- FULLTEXT chunks get a **deterministic placeholder vector** (all-ones) instead of a real API call, saving cost and latency. The comment explains why all-ones (not all-zeros) is used (Lucene COSINE KNN NaN guard).
- `EmbeddingStoreSupplier` implements `DisposableBean` to close the Lucene `IndexWriter` on context shutdown.
- `SemanticEdgeBuilder` uses a `try-with-resources` `ExecutorService` with daemon threads, ensuring no thread leak.
- `EmbeddingExportService` uses `BufferedWriter` for output and streams JSONL line-by-line (no full-file buffering).

**Negative:**
- **`synchronized (storeSupplier)`** in `LangChain4JEmbedderImpl.execute()` serializes **all** store writes across the entire application. In a multi-project hub scenario, this is a global bottleneck. The lock should be on the `EmbeddingStore` instance (or a per-store lock), not on the supplier.
- `SignatureBatch.run()` calls `store.readAllVectors(filter)` to load **all** project chunks into memory, then iterates them to build the cluster map, then iterates again to build upserts. For a large project (tens of thousands of chunks with 1024-d vectors), this is a **significant memory spike** (~92 MB per the `SemanticEdgeBuilder` comment, plus the metadata maps).
- `SemanticGraphBatch.run()` also calls `store.readAllVectors(projectFilter(project))` and then builds adjacency maps, cluster maps, and upsert lists—all in memory. Two full reads of the index (one in `SemanticGraphBatch`, one in `SignatureBatch`) occur sequentially.
- `EmbeddingImportService` calls `storeIdChecker.needsImport(store, record.id())` **per record** in a batch. For a Lucene store, this is a `hasMatch` query per record—O(N) index lookups per batch. A batch-level existence check would be far more efficient.
- `EmbeddingExportService.countInputLines` opens the input stream a **second time** just to count lines, then the actual export opens it a third time. For encrypted files, this means three decryption passes.

---

## 4. Strengths & Best Practices

1. **Bandwidth-Aware Parallelism with Empirical Justification.** The `AUTO_PARALLELISM_CAP = 4` in `SemanticEdgeBuilder` is backed by measured benchmarks and a clear explanation of *why* more threads are worse. This is a textbook example of performance engineering with data.

2. **Deterministic Placeholder Vectors for FULLTEXT.** Avoiding a real embedding API call for non-semantic content (FULLTEXT markers) while still maintaining index integrity is a smart cost/quality trade-off. The all-ones vector choice is well-reasoned (avoids Lucene NaN, scores ~0.5 against any query).

3. **Clean Pipeline Gating.** The `ingestionSucceeded` AtomicBoolean in `EmbeddingService` ensures that enrichment (semantic graph, signatures) is skipped if ingestion fails. This prevents a corrupted index from being further "enriched" with garbage.

4. **Non-Fatal Sidecar Loading.** `AstNeighboursLoader` returns an empty map on any I/O or crypto failure, with a warning log. The pipeline degrades gracefully—chunks simply lack AST neighbours—rather than aborting.

5. **Embedding Compatibility Checker.** The `EmbeddingCompatibilityChecker` with its three-tier verdict (COMPATIBLE / PARTIALLY_COMPATIBLE / INCOMPATIBLE) and configurable thresholds is a well-designed guard against a real-world failure mode (cross-platform floating-point divergence).

6. **Consistent Use of Records for Value Objects.** `SemanticEdge`, `EdgeConfig`, `CheckReport`, `Neighbor` are all immutable records with clear field semantics. The `EdgeConfig` backward-compatible constructor is a nice touch.

7. **Proper Resource Lifecycle Management.** `EmbeddingStoreSupplier` implements `DisposableBean` to close the Lucene writer. `SemanticEdgeBuilder` uses `try-with-resources` for the `ExecutorService`. `AstNeighboursLoader` uses `try-with-resources` for `InputStream`.

8. **Meaningful Javadoc on Non-Obvious Decisions.** The `synchronized` block, the placeholder vector rationale, the parallelism cap, and the `EmbeddingStoreSupplier` "never a second writer" comment all explain *why*, not just *what*.

9. **Unique Bean Names for Multi-Module Scanning.** `@Bean("tibedRun")` and `@Component("tibedCliArgsParser")` with comments explaining the hub's multi-module scan prevent bean-name collisions.

10. **`@ConditionalOnProperty` for Mode Switching.** The `run` bean is active only when `prjxp.hub.enabled=false` (CLI mode), cleanly separating CLI and hub execution paths.

---

## 5. Identified Risks & Technical Debt

### 5.1 Tight Coupling to `LuceneEmbeddingStore` (HIGH)

The `EmbeddingStore<TextSegment>` interface is the intended abstraction, but **six classes** perform `store instanceof LuceneEmbeddingStore` checks or call Lucene-specific methods (`readAllVectors`, `searchKnn`, `hasMatch`, `upsertAll`):

- `EmbeddingService` (reset filter, enrichment dispatch)
- `EmbeddingImportService` (reset filter)
- `SignatureBatch` (constructor parameter type)
- `SemanticGraphBatch` (constructor parameter type)
- `SemanticEdgeBuilder` (constructor parameter type)
- `StoreIdChecker` (instanceof for `hasMatch`)

**Impact:** Replacing Lucene with any other vector store requires modifying every one of these classes. The abstraction is **leaked** and the code is effectively Lucene-specific.

### 5.2 Global Synchronization on a Spring Bean (HIGH)

```java
synchronized (storeSupplier) {
    store.addAll(embeddings, segments);
}
```

`storeSupplier` is a Spring singleton. Synchronizing on it serializes **all** embedding writes across all projects, all threads, and all callers. In a hub scenario with concurrent project processing, this is a **global write bottleneck**. The lock should be on the `EmbeddingStore` instance or a dedicated per-store `ReentrantLock`.

### 5.3 Silent Failure in Import Path (HIGH)

`EmbeddingImportService.execute()` catches the outer `Exception` and logs it. The `CommandLineRunner` in `TiBedCliApp` then exits with code 0. The operator has **no indication** that the import was partial or failed. There is no exit-code propagation, no `System.exit(1)`, and no partial-state marker.

### 5.4 No Retry / Circuit Breaker for Embedding API (MEDIUM)

`LangChain4JEmbedderImpl.execute()` calls `embeddingModel.embedAll(...)`. If the API is rate-limited, times out, or returns a 5xx, the exception propagates to `EmbeddingService.embedChunk`, which logs it and returns `false`. The pipeline then **continues to the next batch** and calls the same dead API again. There is no retry with backoff, no circuit breaker, and no early-abort after N consecutive failures.

### 5.5 Per-Record Existence Checks in Import (MEDIUM)

`EmbeddingImportService.importBatch` calls `storeIdChecker.needsImport(store, record.id())` for **every record** in the batch. For a Lucene store, this is a `hasMatch` query per record. For a batch of 100 records, that's 100 index lookups. A batch-level query (e.g., `store.search` with an `In` filter on all IDs) would reduce this to 1 lookup.

### 5.6 Duplicated Full-Index Reads (MEDIUM)

`SemanticGraphBatch.run()` and `SignatureBatch.run()` each call `store.readAllVectors(projectFilter(project))` independently. For a project with 22,500 chunks × 1024-d vectors (~92 MB), this means **two full index reads** into heap memory, sequentially. The data is identical; a shared read or a streaming approach would halve the memory peak.

### 5.7 `EmbeddingStoreSupplier` Contract Mismatch (LOW)

`getStore(String name)` accepts a project name but ignores it when a shared bean is present. The method signature implies per-name store creation, but the implementation is a singleton. The `name` parameter is only used in a log message. This is a misleading API.

### 5.8 `System.exit(0)` in CLI Parser (LOW)

`CliArgsParser.parse()` calls `System.exit(0)` on parse failure, bypassing Spring's shutdown lifecycle. `DisposableBean.destroy()` callbacks (e.g., closing the Lucene `IndexWriter`) will **not** run, potentially leaving the index in a corrupted state.

### 5.9 Duplicated Utility Methods (LOW)

`firstNonBlank(String...)` is defined identically in both `EmbeddingExportService` and `EmbeddingImportService`. This should be a shared utility.

### 5.10 `EmbeddingExecutor.embed()` Default Throws (LOW)

The default `embed()` method throws `UnsupportedOperationException`. A new executor that only implements `execute()` will compile fine but will **crash at runtime** when `EmbeddingExportService` calls `embed()`. A `default` that returns `List.of()` with a warning, or a separate `EmbeddingExporter` interface, would be safer.

### 5.11 No Visible Test Coverage

No test classes are present in the provided codebase. Given the complexity of the pipeline (batching, parallelism, crypto, Lucene interaction), the absence of tests is a significant risk.

---

## 6. Actionable Recommendations

### Priority 1 – Critical (Address Immediately)

| # | Action | Rationale |
|---|---|---|
| 1.1 | **Introduce a `VectorStore` domain interface** that exposes the operations actually used (`readAll`, `searchKnn`, `hasMatch`, `upsertAll`, `removeAll`, `addAll`) and is implemented by `LuceneEmbeddingStore`. Replace all `instanceof LuceneEmbeddingStore` checks and direct `LuceneEmbeddingStore` constructor parameters with this interface. | Eliminates the Lucene coupling across 6 classes. Enables store replacement without touching business logic. |
| 1.2 | **Replace `synchronized (storeSupplier)` with a per-store lock.** Either add a `ReentrantLock` to the `EmbeddingStore` implementation, or synchronize on the `store` instance itself. | Removes the global write bottleneck. Allows concurrent writes to different stores. |
| 1.3 | **Propagate import failure to the process exit code.** In `EmbeddingImportService.execute()`, rethrow or set a flag that `TiBedCliApp`'s `CommandLineRunner` checks to call `System.exit(1)`. Add a `--strict` flag for the import to fail-fast on the first bad batch. | Prevents silent partial imports. Gives the operator a clear signal. |

### Priority 2 – High (Address in Next Sprint)

| # | Action | Rationale |
|---|---|---|
| 2.1 | **Add a retry-with-backoff + circuit-breaker** around `embeddingModel.embedAll(...)` in `LangChain4JEmbedderImpl`. Use Spring Retry (`@Retryable`) or Resilience4j. After N consecutive failures, abort the pipeline early. | Prevents the pipeline from hammering a dead API for every remaining batch. |
| 2.2 | **Batch the existence check in import.** Replace the per-record `needsImport` call with a single batch query (e.g., `store.search` with an `In` filter on all chunk IDs in the batch). | Reduces O(N) index lookups to O(1) per batch. Significant I/O savings for large imports. |
| 2.3 | **Share the full-index read between `SemanticGraphBatch` and `SignatureBatch`.** Either pass the `List<VectorChunk>` from one to the other, or read it once in `EmbeddingService` and pass it to both. | Halves the memory peak and eliminates a redundant full-index scan. |
| 2.4 | **Replace `System.exit(0)` in `CliArgsParser` with a `CliAbortException`** that the `CommandLineRunner` catches to exit gracefully, allowing Spring's shutdown lifecycle to run. | Prevents Lucene index corruption from an unclean shutdown. |

### Priority 3 – Medium (Address in Backlog)

| # | Action | Rationale |
|---|---|---|
| 3.1 | **Extract `EmbeddingService` into a `PipelineOrchestrator`** that delegates to focused sub-services: `ChunkIngestionService` (JSONL read + embed + store), `SemanticGraphEnricher`, `SignatureEnricher`. The orchestrator handles the gate logic and mode dispatch. | Reduces the 11-dependency fan-out. Each sub-service has a single responsibility. |
| 3.2 | **Unify logging to SLF4J.** Replace `@Log` (JUL) with `@Slf4j` (Lombok) or `LoggerFactory` across all classes. | Consistent logging in a Spring Boot app. Avoids the JUL/SLF4J bridge confusion. |
| 3.3 | **Extract `firstNonBlank` to a shared utility class** (e.g., `de.spraener.prjxp.common.util.Strings`). | Eliminates duplication. |
| 3.4 | **Fix the `EmbeddingStoreSupplier.getStore` contract.** Either remove the `name` parameter (it's unused in the shared-bean path) or document clearly that it is only used for logging. Alternatively, support per-name stores if that is a real requirement. | Eliminates the misleading API. |
| 3.5 | **Replace the `embed()` default-throw in `EmbeddingExecutor`** with a separate `EmbeddingExporter` interface, or make the default return `List.of()` with a warning log. | Prevents runtime `UnsupportedOperationException` for executors that don't support export. |
| 3.6 | **Eliminate the double file-open in `EmbeddingExportService`.** Combine `countInputLines` and the actual read into a single pass, or cache the line count from the first open. | Saves one full file read + decryption pass. |

### Priority 4 – Long-Term / Strategic

| # | Action | Rationale |
|---|---|---|
| 4.1 | **Add a test suite.** At minimum: unit tests for `PxChunk2TextSegmentConverter`, `AstNeighboursMerger`, `EmbeddingCompatibilityChecker`, `EdgeConfig`, `SemanticEdgeBuilder` (with a mock store), and integration tests for the full pipeline with an in-memory or temp-dir Lucene store. | The pipeline's correctness (batching, dedup, enrichment gating, crypto) is complex and currently unverified. |
| 4.2 | **Introduce a `PipelineContext` object** that carries the project, store, config, and intermediate results (chunk list, AST neighbours) through the pipeline stages, replacing the current pattern of passing individual parameters to each batch method. | Reduces parameter sprawl. Makes the pipeline data flow explicit and testable. |
| 4.3 | **Consider a streaming / paged approach for `readAllVectors`.** For very large projects, loading all vectors into heap is a scalability ceiling. A paged or cursor-based API on the `VectorStore` interface would allow the enrichment batches to process in windows. | Removes the O(N) memory ceiling. |
| 4.4 | **Define a `TransferSession` lifecycle more explicitly.** The current code resolves passwords, opens encrypted streams, and manages `TransferSession` objects across multiple services. A dedicated `TransferContext` with clear open/close semantics would reduce the risk of leaked resources or password handling errors. | Tightens the security-critical transfer path. |

---

*Assessment generated for the `de.spraener.prjxp.tibed` module of the PrjXP ecosystem. Scope: 14 source files, ~1,200 lines of Java. External dependencies (LangChain4J, Lucene, Spring Boot, Apache Commons CLI, Jackson, Lombok, dotenv) are assumed to be at their declared versions.*

_This document was generated with .dp and gemini-3-flash-preview_

