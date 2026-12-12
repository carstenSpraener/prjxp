# 12. Glossary

| Term | Definition |
|---|---|
| **PxChunk** | The central data unit of prjxp: a text fragment with logical identity (`id`), MIME type, file coordinates, hierarchy link (`parent`), split position (`part`/`total`), embedding prefix, project stamp and a metadata map. Produced by chunk-norris, stored in Lucene, consumed by retrieval. |
| **Chunk** / **Chunking** | Decomposition of a file into `PxChunk`s. In prjxp this is *structural* (AST-based for code) rather than a blind sliding window. |
| **Chunker** | A `PxChunker` implementation (or `@Chunker`-annotated method) that converts one file into a stream of chunks for a given `PxFileType`. |
| **Broker** (`ChunkerBroker`) | A registry of chunkers; discovered via Java `ServiceLoader` and classpath scanning. `ChunkerFactory` aggregates all brokers (incl. `LanguagePackBroker`) for file→chunker selection. |
| **LanguagePack** | The unit that bundles everything prjxp needs for one language: a chunking side (`findPxChunkers`/`listPostWalkChunkers`), a retrieval side (`retriever`), optional readers (`fileViewProvider`), an optional code graph (`codeGraph`, driven by the host's `CodeGraphCoordinator`), the MIME type and the chunkable file extensions (`fileExtensions`). Built-in packs are Spring beans; external packs come from plugin JARs. |
| **Language pack plugin** | A fat JAR in the plugin directory (`./language-packs`) that provides a `LanguagePack` via the `LanguagePackProvider` SPI. Loaded at startup into its own isolating class loader (parent-first for `de.spraener.prjxp.**` + `org.slf4j.**`, child-first otherwise); never a Spring bean. |
| **LanguagePackRegistry** | The single resolved view over all packs (built-in + plugin, plugin wins on language conflict) in prjxp-common; consumed by chunking, retrieval and the grep language filter. `supportedFileExtensions()`/`defaultChunoWhiteList()` union the packs' `fileExtensions()` for a new project's whitelist. |
| **Default chunker whitelist** | The `chunoWhiteList` a new or GitHub-imported project starts with: the comma-separated union of all loaded packs' extensions (e.g. `bas,cls,cs,frm,gd,java,tex,ts,vb`). `java,ts` is only the fallback when no pack declares extensions; a project may always narrow it. |
| **LanguagePackBroker** | The chunk-norris broker that exposes pack chunkers to the `ChunkerFactory` selection logic. |
| **RetrieverRegistry** | The golden-retriever merged view over all `GoldenRetriever`s: pack-provided retrievers (dedup by language) plus plain retriever beans not owned by any pack. |
| **Post-walk chunker** | A `@PostWalkChunker` method (no file argument) that runs after the whole tree walk — used for project-wide units such as the Java dependency graph. |
| **Veto** | A `@ChunkVeto` predicate over a file path that excludes the file from chunking (build artifacts, oversized files, hidden files, images, whitelist misses). |
| **Unit** | A logical chunking unit (e.g. one method, one class frame). All parts of a split unit share the same `id`; units link to their container via `parent`. |
| **Class frame** | The synthesized skeleton of a class: package + imports + javadoc + header + fields + method signature lines. Serves as the tree root for a class and as the "skeleton" view in `vectorSearch`. |
| **Forest of Trees** | Golden-Retriever's model for search results: hits are grouped into trees via `parent` links (one tree per logical root, e.g. class); several trees form a forest that is ranked, enriched and budgeted before reaching the LLM. |
| **Enrichment** | The deterministic expansion of raw search hits into coherent context (frame + method bodies + javadoc, deduplicated) performed by a prompt session/modifier. |
| **Veto system (retrieval)** | Validator predicates (`Function<String,Boolean>`) applied to enriched tree contexts that can reject noise before it reaches the LLM. |
| **Content budget** | Hard character caps on generated context: per-retriever (50k), global across retrievers (60k), reader output (100k). Skipped content is reported. |
| **Search ladder** | The staged retrieval strategy exposed via MCP: `vectorSearch` (semantic discovery) → `grep` (exact full-text) → `readFile` / `readBySignature` (complete source views). |
| **Skeleton mode** | `vectorSearch` behavior for *non-hit* methods: only the signature is shown (bodies are replaced by signatures) to keep context small. |
| **Embedding prefix** | Text (e.g. `package ClassName`) prepended to a chunk's content before embedding, to disambiguate identical methods in different classes. |
| **Symbol metadata** | Index fields written by code chunkers (Java, C#; `symbol_fqn`, `symbol_name`, `symbol_type`, `symbol_container_fqn`, `symbol_signature_hash`) enabling deterministic lookup for `readBySignature`. |
| **Code graph** | The typed relationship graph of a project, produced optionally by language packs during chunking (`CodeGraphBuilder`), weighted and merged by the host, persisted as `<jsonlBase>.graph.json`. Consumed by the `graph*` MCP tools. Today Java and C#. |
| **Graph node id** | The identity of a graph node — deliberately identical to the chunk id (`FQN` / `FQN#method(params)` for Java, `Namespace.Type` / `Namespace.Type.Method(params)` for C#). This identity lets the host stamp `graph_node` without a mapping table. |
| **`graph_node`** | Chunk metadata key holding the graph node id of the chunk; input for Leiden enrichment and for the graph tools' chunk→node lookup. |
| **Leiden cluster** | Community cluster id assigned by the host weighting (`leiden_cluster_id`, `leiden_weight`), stamped on type-level chunks; prefixed with the language in multi-language projects (`java:c0`). |
| **Precision-first resolution** | Graph builders emit an edge only when the target resolves to exactly one project-internal symbol; ambiguous or external names produce no edge. |
| **File view** | A complete source rendering of one file reconstructed from its index chunks by a language-specific `FileViewProvider` (splicing frames, methods and docs at their line coordinates). A *view*, not a byte-identical file. |
| **JSONL** | JSON Lines — the pipeline transfer format: one `PxChunk` per line, streamable and pipe-able; optionally AES-256-GCM encrypted. |
| **Transfer (modes)** | Tibed's `STORE` / `EXPORT` / `IMPORT` modes; EXPORT/IMPORT move (optionally encrypted) records between machines for offline embedding. |
| **Project stamp** | The `pxchunk_project` metadata value set at embed time; the mechanism that separates multiple projects inside one shared Lucene index. |
| **Project registry** | The addressing facade of the mcp-server: `HubProjectRegistry` (directory-driven, runtime registration, lifecycle tracking) — the only registry. |
| **Hub** | The multi-project deployment mode of the mcp-server: one container, shared project-stamped index, import watcher (tars + `prjxp.yaml` markers), in-process pipeline on a single FIFO worker, web UI. |
| **Marker file** (`prjxp.yaml`) | A per-project configuration/marker file; in the hub, its presence registers a *live* project for in-place embedding. |
| **Lifecycle status** | Hub project states: `importing → chunking → embedding → ready` (or `failed`). Only `ready` projects are searchable/listed. |
| **Reindex status** | Per-run pipeline stage exposed as `reindexStatus` (`IDLE`, `CHUNKING`, `EMBEDDING`, `IMPORTING`, `ENRICHING`, `DOCPIPE`, `COMPLETE`, `FAILED`) with a per-phase `reindexProgress` of 0–100. |
| **Embedding profile** | The resolved set of embedding settings a project uses: model, type, endpoint, key, dimension, timeout, query prompt. Merged from the project's `prjxp.yaml` over the global `prjxp.embedding.*` by `ProjectEmbeddingModelResolver`; `null` = inherit, `""` query prompt = explicitly no prefix. |
| **Index meta** | `index-meta-<project>.json` next to the Lucene index: model, dimension and chunk count the index was built with. Written only by full builds/embedding imports; a mismatch with the configured profile blocks search (drift guard). |
| **Enrichment** | Post-embedding layers written into the swapped index: semantic graph (kNN + Leiden clusters) and TF-IDF/c-TF-IDF signatures. Runs in the hub as the `ENRICHING` reindex phase. |
| **Boilerplate chunk** | A chunk whose whitespace-normalized text is identical in at least `prjxp.semanticGraph.boilerplateMinFiles` distinct files (page preamble, generated header, license block). Excluded from the semantic graph so it cannot form a topic-less cluster or contribute a `leiden_weight`. |
| **Scoped reset** | Deleting only one project's chunks from the shared index (`removeAll(pxchunk_project = X)`) before re-embedding. |
| **TEI** | `text-embeddings-router` — a CPU embedding server that can be used as an *external* OpenAI-compatible endpoint. It is not part of the image; the application never runs inference itself. |
| **MCP** | Model Context Protocol — the standard through which AI clients (opencode, Copilot) call prjxp's tools over streamable HTTP. |
| **RAG** | Retrieval-Augmented Generation — the overall pattern: retrieve project context, inject it into an LLM prompt. |
| **KIChat** | prjxp's chat abstraction over LangChain4j `ChatModel`s, selected by name or *stereotype* (e.g. `javadoc`), with optional MCP-client decoration. |
| **Stereotype** | A semantic role label for a configured chat model (e.g. `javadoc`) that docpipe jobs use to pick the right LLM. |
| **DocPipe** | The documentation pipeline: `.dp/documents.json` jobs → Handlebars prompt templates with resolvers (`gr`, `source-dump`, `groovy`, …) → LLM → output files. In the hub it runs after a finished root pipeline, is **model-gated** (skipped with a warning when a required stereotype has no usable chat model) and **non-fatal**: the project stays searchable and reaches `READY`. |
| **Documentation Paradox** | prjxp's design stance: zero manual Javadoc — the tool documents itself with its own retrieval pipeline. |
| **Coverage ratchet** | A per-module JaCoCo line-coverage minimum enforced on `check` that may only be raised, never lowered. |
| **cwd project** | The synthetic fallback project (name `cwd`, rootDir `.`, whitelist `java,ts`) created when no project is configured. |
