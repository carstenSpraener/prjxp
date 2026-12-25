# 5. Building Block View (Static)

## 5.1 Whitebox: Whole System (Level 0)

```mermaid
flowchart TB
    subgraph apps ["Executable applications (shadow fat JARs)"]
        CN["chunk-norris<br/>CLI: chunk → JSONL"]
        TIB["tibed<br/>CLI: embed / export / import"]
        MS["mcp-server<br/>MCP + REST + Hub runtime"]
        DP["docpipe<br/>CLI: doc generation"]
    end

    subgraph libs ["Library modules"]
        GR["golden-retriever<br/>RAG engine"]
        LS["lucene-store<br/>Lucene index + DAO"]
        PC["prjxp-common<br/>shared kernel"]
    end

    ORA[("oragel — incubator,<br/>not in default build")]
    LPC[("lp-csharp — external plugin<br/>(standalone build, not in root)")]
    LPT[("lp-typescript — external plugin<br/>TypeScriptCodeGraphBuilder<br/>(standalone build, not in root)")]
    LPVB[("lp-visualbasic — external plugin<br/>VisualBasicCodeGraphBuilder<br/>(standalone build, not in root)")]
    LPS[("lp-gdscript — external plugin<br/>GdscriptCodeGraphBuilder<br/>(standalone build, not in root)")]
    LPLG[("lp-cobol / lp-jcl / lp-pl1 — legacy host packs<br/>code graph + retriever + file view + skeletonizer")]
    LPM[("lp-mathematics — prose pack<br/>chunker only (.tex)")]

    MS --> GR
    MS --> LS
    MS -.->|"hub: in-process pipeline"| CN
    MS -.->|"hub: in-process pipeline"| TIB
    DP --> GR
    CN --> PC
    TIB --> LS
    TIB --> PC
    GR --> LS
    GR --> PC
    LS ==>|"api"| PC
    ORA -.-> GR
    LPC ==>|"compileOnly: host API"| PC
    LPC -.->|"plugin JAR, own class loader"| CN
    LPC -.->|"plugin JAR, own class loader"| MS
    LPT ==>|"compileOnly: host API"| PC
    LPT -.->|"plugin JAR, own class loader"| CN
    LPT -.->|"plugin JAR, own class loader"| MS
    LPVB ==>|"compileOnly: host API"| PC
    LPVB -.->|"plugin JAR, own class loader"| CN
    LPVB -.->|"plugin JAR, own class loader"| MS
    LPS ==>|"compileOnly: host API"| PC
    LPS -.->|"plugin JAR, own class loader"| CN
    LPS -.->|"plugin JAR, own class loader"| MS
    LPLG ==>|"compileOnly: host API"| PC
    LPLG -.->|"plugin JAR, own class loader"| CN
    LPLG -.->|"plugin JAR, own class loader"| MS
    LPM ==>|"compileOnly: host API"| PC
    LPM -.->|"plugin JAR, own class loader"| CN

    style PC fill:#e8f0fe,stroke:#4285f4
    style LS fill:#fef7e0,stroke:#f9ab00
```

**Rationale:** strict layering — every module depends only on `prjxp-common` (the shared
kernel) and, where retrieval/storage is needed, on `lucene-store`. Only the *applications*
compose libraries; `mcp-server` is the only module that sees all of them (it must, because
hub mode runs the whole pipeline in one process). `lucene-store` exposes `prjxp-common`
as **api** (its DAO types appear in its public signatures). `lp-csharp` is the one
exception to "in the root build": it is a **standalone Gradle project** that depends on
`prjxp-common` as a *published Maven artifact* (`compileOnly`) and ships as a plugin JAR
loaded at runtime into an isolating class loader (see [09](09_design_decisions.md) D15).
`lp-visualbasic`, `lp-typescript`, `lp-gdscript`, `lp-cobol`, `lp-jcl`, `lp-pl1` and
`lp-mathematics` follow the same pattern. Every code pack ships a `CodeGraphBuilder`
that the host's `CodeGraphCoordinator` drives for graph-based re-ranking (Leiden
clustering) of their chunks; the three legacy packs (COBOL, JCL, PL/I) additionally ship
retriever, file view and source skeletonizer. `lp-mathematics` is a prose pack (chunker
only, `prose() = true`).

### Contained building blocks (Level 1 black boxes)

| Black box | Purpose / Responsibility | Interface(s) | Quality characteristics |
|---|---|---|---|
| **prjxp-common** (`de.spraener.prjxp.common`) | Shared kernel: `PxChunk` model + metadata keys, config binding (`PrjXPConfig`, `ProjectDefinition`, store/chat/MCP references), **dotenv environment binding** (`DotEnvEnvironmentPostProcessor`), **source MIME sets** (`SourceMimes.DOC_MIMES`), chat abstraction (`KIChat`, `KIChatProvider` + per-server suppliers: Ollama, OpenAI-compatible, Gemini, LM Studio, Azure), **MCP client infrastructure** (`McpClientManager` with stdio + **Streamable HTTP transport** and `ApplicationReadyEvent` retry, `McPEnablingKIChatDecorator` for tool-enabled LLMs with system prompts), store abstractions (`PxChunkDao`, `PxChunkDaoProvider`), **language pack infrastructure** (`LanguagePack` incl. `isSemanticGraphNode`, `LanguagePackProvider`, `LanguagePackRegistry` incl. `packsForMime`, `LanguagePackPluginLoader` + `ApplicationContextInitializer` bootstrap, isolating `PluginClassLoader`), **code-graph contract** (`CodeGraphBuilder`, `CodeGraph`, `GraphNode`/`GraphEdge`/`EdgeType`, `GraphMetadata`), transfer crypto (AES-256-GCM/PBKDF2), annotations (`@Chunker`, `@ChunkVeto`, `@Retriever`, `@PreWalk`, `@PostWalkChunker`, `@ChunkNorrisComponent`), capability registry types, reader SPI (`FileViewProvider`), error log service. | Java API (no own process) | Dependency of all modules; keeps the `PxChunk` contract in exactly one place. LangChain4j MCP **1.21.0-beta31** for `StreamableHttpMcpTransport`. |
| **chunk-norris** (`de.spraener.prjxp.chuno`) | CLI chunking framework: walks a project tree, applies vetoes, selects & runs chunkers per file (SPI + `LanguagePackBroker` for built-in/plugin packs), writes JSONL (optionally encrypted). Builds the per-run **code graph** from all pack builders (`CodeGraphCoordinator`: per-language weighting, multi-language merge), writes `*.graph.json` + `*.ast-neighbours.json`, and enriches chunks with `graph_node`/`leiden_cluster_id`/`leiden_weight`. | `ChunkNorris` main; `ChunkerBroker` SPI (`META-INF/services/de.spraener.chuno.ChunkerBroker`); `PxChunker`; `@Chunker`/`@PostWalkChunker` discovery; `VetoRegistry`; `LanguagePackBroker`; `CodeGraphCoordinator`. | Parallel file processing; per-file fault isolation (parse errors → empty stream, run continues); graph build never aborts a run. |
| **lucene-store** (`de.spraener.prjxp.lucene`) | File-based vector + full-text index: `LuceneEmbeddingStore` (LangChain4j `EmbeddingStore`, KNN search, filter-based delete), `LucenePxChunkDao` (project-scoped DAO: vector/full-text/index search, find-by-id/metadata), Spring auto-configuration. | `EmbeddingStore<TextSegment>`, `PxChunkDao`; `LuceneStoreAutoConfiguration`. | Single-writer index; stale-lock recovery; read/write locking. |
| **tibed** (`de.spraener.prjxp.tibed`) | Batch embedding engine: reads JSONL in batches, embeds via LangChain4j `EmbeddingModel`, writes to the store. Modes: **STORE** (default), **EXPORT** (chunks → `embedding.jsonl` with vectors, encrypted transfer), **IMPORT** (`embedding.jsonl` → store). | `TiBedCliApp` main; `EmbeddingService.executeForProject()` (in-process use by hub). | Incremental embed (`StoreIdChecker` skips existing ids); project-scoped reset; batch size per project. |
| **golden-retriever** (`de.spraener.prjxp.gldrtrvr`) | RAG engine: `RetrieverRegistry` (merged view over pack-provided + plain `GoldenRetriever` beans), per-language retriever packs (Java) + Markdown retriever; TypeScript via the `lp-typescript` plugin, Visual Basic via the `lp-visualbasic` plugin, chunk ranking services/rankers, prompt sessions with **Forest of Trees** reconstruction, `GRPromptEnrichment` (search + fallback iteration + budgets), per-language `FileViewProvider`s, Javadoc enricher. | `RetrieverRegistry.all()`, `GoldenRetriever` (buildPromptForFindings / retrieveSearchHits), `GRPromptEnrichment.enrich(...)`, `FileViewProvider` beans. | Deterministic context construction; global content budget across retrievers. |
| **mcp-server** (`de.spraener.prjxp.mcp`) | Runtime: Spring AI MCP server (streamable) with the search-ladder tools `vectorSearch`, `grep`, `readChunks`, `readFile`, `readBySignature`, `listProjects`, `listFiles`, `listConfig`, the **typed-graph tools** `graphFile`, `graphNode`, `graphCluster`, `graphClusterOverview`, `graphSearch` and the **semantic-graph tools** `semanticGraphOverview`, `semanticGraphCluster`, `semanticGraphNode`; REST API + OpenAPI; project registry (`HubProjectRegistry`); search capability registry; reader services (language-agnostic `SymbolReaderService`); `LanguagePackRegistry` (plugin packs visible to grep language filter + retrieval + default whitelist); `ProjectGraphStore` + `FileGraphService` (lazy, mtime-invalidated per-project graph, `FULL` and `AGGREGATED` content levels); `SemanticGraphService`; setup wizard + embedding model discovery; **hub package** (import poller, tar extractor with security limits, pipeline orchestrator, lifecycle service, projects REST + web UI). | `McpServer` main; MCP endpoint `/mcp`; REST `/prjxp/*`; web UI `/`. | Strictest coverage ratchet (0.86); compatibility filter for legacy MCP protocol versions. |
| **docpipe** (`de.spraener.prjxp.docpipe`) | Documentation pipeline: reads jobs from `.dp/documents.json`, resolves Handlebars prompt templates via pluggable resolvers (`gr` → golden-retriever enrichment, `source-dump`, `source-skeleton`, `groovy` scripts, `url`, `current-file`, **`mcp-project`** → project context for MCP tool usage), calls LLMs by stereotype, writes output files. The LLM can use **MCP tools over HTTP** (via `McPEnablingKIChatDecorator`) to query the prjxp MCP server (`vectorSearch`, `grep`, `readFile`, `readBySignature`) for embedded project information during content generation. | `DocPipeCliApp` main; `.dp/` job configuration directory. | Parallel task execution (fixed pool, `prjxp.docpipe.maxthreads`); misconfigured jobs degrade to empty job instead of aborting; MCP tool loop runs transparently inside `String chat(String)`. |
| **oragel** (`de.spraener.prjxp.oragel`, *incubator*) | Experimental interactive CLI: prompt sources + enrichment events, console log listener. Scans `gldrtrvr` beans. | `OragelCliApp` main. | **Not included** in the default `settings.gradle`; experimental, no stability promise. |

> Placeholder: `prjxp-launcher` is listed in `settings.gradle` but contains no sources yet
> (reserved for a future unified launcher).

## 5.2 Level 2 — Whitebox per Module

### 5.2.1 prjxp-common

```mermaid
flowchart LR
    subgraph model ["model"]
        PX["PxChunk<br/>id mime file parent part/total<br/>fromLine/toLine size/overlap<br/>embeddingPrefix project metadata"]
        SH["SearchHit"]
        FV["FileView / MethodView<br/>SymbolReadResult"]
        SM["SymbolMetadata<br/>symbol_* keys + SHA-256 sig hash"]
    end
    subgraph config ["config"]
        CFG["PrjXPConfig<br/>prjxp.* binding:<br/>activeProject, projects[],<br/>embeddingStores[], chatModels[],<br/>mcpServers[], transfer"]
        PD["ProjectDefinition<br/>name rootDir jsonlFile<br/>chunoWhiteList tibedBatchSize<br/>tibedResetStore"]
    end
    subgraph chat ["chat"]
        KIP["KIChatProvider<br/>byName / byStereotype"]
        KIM["KIChatModelProvider<br/>supplier loop + cache"]
        SUP["ChatModelSuppliers:<br/>Ollama   OpenAI-compatible<br/>Gemini   LMStudio   Azure"]
        KIW["KIChatModelWrapper / KIChat<br/>+ McPEnablingKIChatDecorator<br/>(system prompt + MCP tool loop)"]
    end
    subgraph store ["store"]
        DAO["PxChunkDao<br/>findById findByMetaData<br/>findRelevant searchFullText<br/>searchByIndex searchVector"]
        DAP["PxChunkDaoProvider<br/>register/unregister   get(name)"]
    end
    subgraph language ["language (host API for plugins)"]
        LP["LanguagePack<br/>language() mimeType()<br/>fileExtensions() ?<br/>findPxChunkers() listPostWalkChunkers()<br/>retriever() fileViewProvider()<br/>codeGraph() ?<br/>isSemanticGraphNode(mime, metadata) ?<br/>bind(PxChunkDaoProvider)"]
        LPP["LanguagePackProvider<br/>(SPI, no-arg create())"]
        LPR["LanguagePackRegistry<br/>built-in + plugin packs<br/>mimeByLanguage() packsForMime()<br/>supportedFileExtensions()<br/>defaultChunoWhiteList()"]
        LPL["LanguagePackPluginLoader<br/>one PluginClassLoader per JAR<br/>parent-first: prjxp + slf4j"]
        LBI["LanguagePackBootstrapInitializer<br/>(spring.factories, pre-Bean)"]
    end
    subgraph transfer ["transfer"]
        TC["TransferCrypto<br/>AES-256-GCM + PBKDF2"]
        TS["TransferSession /<br/>PasswordResolver / Mode"]
    end
    ANN["annotations:<br/>@Chunker @ChunkVeto<br/>@Retriever @PreWalk<br/>@PostWalkChunker<br/>@ChunkNorrisComponent"]
    CAP["capability:<br/>LanguageCapability  <br/>SearchParamDef   IdentifierRules"]
    RDR["reader SPI:<br/>FileViewProvider  <br/>GenericFileViewProvider   ReaderSupport"]
    SM["SourceMimes<br/>DOC_MIMES (markdown, pdf, plain)"]
    ERR["PxLogService / PxLogMessage<br/>error log + exit-code semantics"]
    SCR["ScriptCompileService<br/>Groovy"]

    KIP --> KIM --> SUP
    KIM --> KIW
    DAP -.-> DAO
    LBI --> LPL --> LPR
    LPR -.-> LP
```

Key interfaces:

- `PxChunkDao` — the storage contract used by all retrieval code. Default methods
  (`searchFullText`, `searchByIndex`, `searchVector`) throw `UnsupportedOperationException`
  so non-Lucene stores degrade gracefully.
- `PxChunkDaoProvider.get(projectName)` — `"default"` resolves to the store reference with
  `isDefault=true`; supports runtime `register`/`unregisterByProject` (hub).
- `KIChatProvider.getByStereotype(...)` — docpipe selects LLMs by stereotype (e.g.
  `javadoc`); the MCP client manager decorates chats with external MCP tools via
  `McPEnablingKIChatDecorator` (supports **stdio** and **Streamable HTTP** transports,
  injects system prompt with `defaultProject` context). `unavailabilityReason(stereotype)`
  explains *why* a stereotype cannot be served (no model, or an unresolved `${...}`
  placeholder); `getByName`/`getByStereotype` fail fast with that message instead of
  producing a broken URL at request time.
- `LanguagePack#fileExtensions()` — the file extensions a pack can chunk (without the dot,
  e.g. `Set.of("cs")`). `LanguagePackRegistry.supportedFileExtensions()` unions them over
  built-ins and plugins; `defaultChunoWhiteList()` is the comma-separated form used to
  pre-fill the `chunoWhiteList` of a newly created or GitHub-imported project (the old
  hard-coded `java,ts` remains only as a fallback when no pack declares extensions).
- `LanguagePack#isSemanticGraphNode(mimeType, metadata)` — default `false`; a pack opts
  its frame-level chunks into the semantic graph (Java/TS `classFrame`, COBOL `program`,
  JCL `job`, PL/I `procedure`). `LanguagePackRegistry.packsForMime(mime)` returns **all**
  packs claiming a MIME (Java is split into a chunker half and a retriever half), and
  `SemanticEdgeBuilder` combines their answers with `anyMatch`.
- `SourceMimes.DOC_MIMES` — the one central set of prose MIMEs (`text/markdown`,
  `application/pdf`, `text/plain`); referenced wherever prose is reasoned about without a
  pack (semantic-graph fallback, doc/code edge filtering).

### 5.2.2 chunk-norris

```mermaid
flowchart LR
    MAIN["ChunkNorris<br/>@SpringBootApplication<br/>bean 'chunoRun'<br/>prjxp.hub.enabled gate"]
    ARGS["CliArgsParser<br/>+ PrjXPConfig binding"]
    PROC["ChunkProcess<br/>walk   vetoes   dispatch<br/>JSONL writer (± encrypted)<br/>post-walk"]
    FACT["ChunkerFactory<br/>extends AnnotationBasedChunkerBrokerImpl<br/>+ ServiceLoader brokers"]
    LPB["LanguagePackBroker<br/>(pack chunkers: Java<br/>+ external plugin packs:<br/>csharp gdscript visualbasic typescript<br/>cobol jcl pl1 mathematics)"]
    VETO["VetoRegistry<br/>BeanPostProcessor over @ChunkVeto<br/>StandardVetos: build artifacts, size>1MB,<br/>hidden, images, whitelist<br/>DirectoryVetos: excludeDirNames, excludePaths<br/>lifted by sourceDirNames, sourcePaths"]
    subgraph chunkers ["PxChunker implementations"]
        JC["JavaCodeChunker<br/>JavaParser: imports   methods+javadoc<br/>class frames   symbol_* metadata"]
        MC["MarkdownChunker<br/>file/section/paragraph units"]
        TC2["TextChunker   PdfChapterChunker<br/>+ doc conversion agents:<br/>PDF→MD(Tika)   HTML→MD   DOCX/DOC→HTML<br/>RTF→HTML   TXT→MD   Image→MD"]
        DEPS["JavaDependenciesChunker<br/>(post-walk, jgrapht project graph)"]
    end
    MAIN --> ARGS --> PROC
    PROC --> VETO
    PROC --> FACT --> chunkers
    FACT --> LPB

    style JC fill:#e8f0fe,stroke:#4285f4
```

- **Selection logic:** `ChunkerFactory` aggregates its own annotation-discovered chunkers,
  the `LanguagePackBroker` (built-in + plugin pack chunkers, e.g. C#, TypeScript, COBOL)
  and all `ServiceLoader<ChunkerBroker>` registrations; for a file, every matching
  chunker (`PxFileType` suffix match via `@Chunker(fileTypes=…)`) runs.
- **Java unit structure** (mime `text/x-java-code`, section key `java_code_section`):

  | Unit | id | parent | content |
  |---|---|---|---|
  | imports | `FQN.imports` | `FQN` | import block (also inside frame) |
  | methodDoc | `FQN.sig.javadoc` | method id | javadoc text |
  | method | `FQN.sig` (sig = declaration w/o params) | `FQN` | annotations + real source lines |
  | classFrame | `FQN` (root) | — | synthesized skeleton: package + imports + javadoc + header + fields + signature lines + `}` |

  Long units are split by `ContentSplitter` (`prjxp.java.chunksize:1000`,
  `chunkoverlap:100`) into parts sharing the unit id. Method chunks carry an
  `embeddingPrefix` (`package ClassName`) for vector disambiguation and `symbol_*`
  metadata (FQN, name, type, container FQN, SHA-256 signature hash) for `readBySignature`.
- **File selection:** `VetoRegistry` runs every `@ChunkVeto` per file (no directory pruning).
  `DirectoryVetos.isExcludedDir` matches `excludeDirNames`/`excludePaths`, and
  `StandardVetos.isBuildArtifact` matches the hard-coded `target`/`build`; both share the
  positional `scan()` and both are lifted by `sourceDirNames` or a `sourcePaths` glob
  (`target/generated-sources/**`) — see [08](08_cross_cutting_concepts.md) § File Selection.
- **Document pipeline:** `DocConversionRouter` + `ConversionRoutesConfig` route formats to
  conversion agents (accuracy/cost-estimated routes); results feed the Markdown/Text/PDF
  chunkers. `MetaInfReader` handles META-INF resources. The text fallback
  (`DefaultLineBreakTextChunker`) splits retrieval-sized parts (`prjxp.text.chunksize`,
  default 2000 chars; `prjxp.text.minchunksize`, default 800) at structural boundaries
  (headings keep their underline, blank lines separate paragraphs, lines are never cut).
- **Code graph:** `ChunkProcess` lets the `CodeGraphCoordinator` drive every
  `pack.codeGraph()` builder with one walk (`beginRun` → `process(file)` → `build()`),
  weights each language's raw graph, merges them (node ids are the chunk ids; only
  cluster ids get a `language:` prefix in multi-language projects), writes
  `*.graph.json` + `*.ast-neighbours.json` next to the JSONL, and stamps
  `graph_node`/`leiden_*` onto the chunks during post-walk enrichment. Graph building is
  best-effort: a failing builder never aborts the chunking run.

### 5.2.3 lucene-store

```mermaid
flowchart LR
    subgraph store ["LuceneEmbeddingStore"]
        W["IndexWriter<br/>NIOFSDirectory   stale-lock recovery"]
        S["SearcherManager + ReadWriteLock"]
        KNN["KnnFloatVectorQuery<br/>search(EmbeddingSearchRequest)"]
        FT["TextField 'content' +<br/>StringFields for metadata<br/>(pxchunk_* keys)"]
        RM["removeAll(Filter)   hasMatch   commit"]
    end
    DAO["LucenePxChunkDao<br/>project-scoped filters:<br/>findRelevant (KNN)   searchFullText (TermQuery MUST+FILTER)<br/>searchByIndex (exact, uncapped)   findById/findByMetaData"]
    AC["LuceneStoreAutoConfiguration<br/>@Bean store + one DAO per embeddingStores[] entry"]
    W --> S --> KNN & FT
    AC --> store
    AC --> DAO
```

- Documents store: `content` (analyzed), all `pxchunk_*` metadata as string fields,
  the KNN vector (`KnnFloatVectorField`, dimension validated on write).
- `LucenePxChunkDao` scopes **every** query with `pxchunk_project = <project>` — this is
  the multi-project separation mechanism.

### 5.2.4 tibed

```mermaid
flowchart LR
    MAIN["TiBedCliApp<br/>bean 'tibedRun'<br/>mode switch on transfer.mode"]
    subgraph modes ["execution modes"]
        ES["EmbeddingService<br/>STORE: JSONL → embed → store<br/>scoped reset   incremental"]
        EX["EmbeddingExportService<br/>EXPORT: JSONL → embedding.jsonl (± encrypted)"]
        IM["EmbeddingImportService<br/>IMPORT: embedding.jsonl → store"]
    end
    EXE["EmbeddingExecutor<br/>batched embed calls"]
    EM["LangChain4JEmbedderImpl /<br/>MixedBredEmbedding<br/>(embeddingPrefix-aware)"]
    SUP["EmbeddingStoreSupplier<br/>store per project"]
    SIC["StoreIdChecker<br/>needsImport(id, project) → skip if present"]
    MAIN --> modes --> EXE --> EM & SUP
    ES --> SIC

    style ES fill:#e8f0fe,stroke:#4285f4
```

- `EmbeddingService.executeForProject(pd, store)` is the in-process entry point used by
  the hub; it stamps `project` on every chunk **before** the incremental check.
- `ProjectEmbeddingModelResolver` (prjxp-common) is the single authority that merges a project's
  `prjxp.yaml` overrides with the global `prjxp.embedding.*`. Ingest and query paths both resolve
  the same `EmbeddingProfile`, so a project's documents and queries share one vector space.
- **Semantic graph (`SemanticGraphBatch`)** runs after embedding (`--enrich-only` re-runs it
  without re-embedding): it kNN-searches each input chunk, then Leiden-clusters the edges.
  **Which chunks are nodes is decided by the language packs**: `SemanticEdgeBuilder` looks
  up the chunk's MIME in `LanguagePackRegistry` and asks every matching pack's
  `isSemanticGraphNode(mimeType, metadata)` (frame level per language); only when no pack
  claims the MIME does it fall back to `SourceMimes.DOC_MIMES`. `tibed` itself holds no
  language knowledge. The kNN window, threshold, `k`, `requireMutual` and gamma remain
  host policy. Two rules keep the graph useful on finely chunked corpora:
  edges never connect two parts of the **same logical chunk id** (a document is not its own
  semantic neighbour — otherwise every part's nearest vector is the next part of the same
  file, score 1.0), and the kNN window widens past those parts until `k` cross-document
  neighbours are found. Clusters therefore span documents instead of being one file each.
  In the hub this phase runs between the index swap and `READY`; it is often as expensive as
  embedding itself, so it reports its own `ENRICHING` phase with a 0–100 progress bar
  (kNN 0–95 %, signatures 95–100 %). **Boilerplate suppression:** chunks whose
  whitespace-normalized text is identical in at least `prjxp.semanticGraph.boilerplateMinFiles`
  distinct files (default 3; 0 disables) are not part of the graph — they are page preambles
  and generated headers whose near-identical vectors would otherwise dominate the largest
  clusters (see D20). The graph maps **documentation**: only doc↔code edges are kept
  (code↔code is dropped), so Doc→Code edges let a reader navigate from a document into the
  code. Code-to-code relations are the job of the code graph; a pure-code corpus
  intentionally has no semantic graph.

### 5.2.5 golden-retriever

```mermaid
flowchart LR
    subgraph enrich ["enrichment"]
        GRE["GRPromptEnrichment<br/>vector search (window 50) →<br/>retriever loop   global budget<br/>fallback iteration (grid 0.05, abort below 0.5)"]
        SP["SearchParams<br/>maxResult   minScore   skeletonsOnly<br/>effectiveMinScore   fallbackRounds"]
    end
    RR["RetrieverRegistry<br/>pack retrievers (Java + plugins:<br/>csharp gdscript visualbasic typescript<br/>cobol jcl pl1)<br/>+ plain beans (Markdown)"]
    subgraph retrievers ["GoldenRetriever implementations"]
        JR["JavaRetriever<br/>combine by id → JavaPromptSession"]
        TRS["TypeScriptRetriever"]
        MRD["MarkdownRetriever"]
    end
    subgraph session ["JavaPromptSession — Forest of Trees"]
        CN2["ChunkNode graph<br/>built from parent links"]
        RANK["ChunkRankingService +<br/>JavaChunkRanker / MD<br/>(TS ranker via lp-typescript,<br/>VB ranker via lp-visualbasic)"]
        MOD["JavaPromptModifier<br/>frame + methods + javadoc splice,<br/>skeleton mode"]
    end
    subgraph readers ["FileViewProvider beans"]
        JFV["JavaFileViewProvider<br/>frame + method/doc splice by line coords"]
        MDFV["MarkdownFileViewProvider"]
    end
    JD["JavaDocEnricher<br/>(generated javadoc events)"]

    GRE --> SP
    GRE --> RR --> retrievers
    JR --> session
    readers -.->|"used by mcp-server ReaderService"| GRE
```

- `GRPromptEnrichment.enrich(project, prompt, …)` is the single entry point used by MCP
  `vectorSearch`, REST `/context` and docpipe's `gr` resolver.

### 5.2.6 mcp-server

```mermaid
flowchart LR
    MAIN["McpServer<br/>@ComponentScan de.spraener.prjxp"]
    subgraph mcp ["MCP layer (streamable HTTP /mcp)"]
        TOOL["PrjxpMcpTool<br/>vectorSearch grep readChunks readFile<br/>readBySignature listProjects listFiles listConfig<br/>graph* semanticGraph*"]
        COMPAT["McpCompatibilityFilter<br/>legacy protocol 2025-06-18 rewrite"]
    end
    subgraph rest ["REST layer /prjxp/*"]
        RC["McpRestController<br/>ping   context   projects"]
        VSC["VectorSearchController"]
        GC["GrepSearchController"]
        BC["ByIndexController"]
        MSC["MetaSearchParamsController"]
    end
    subgraph core ["services"]
        VSS["VectorSearchService"]
        GSS["GrepSearchService"]
        RS["ReaderService<br/>lenient path   paging   100k cap"]
        SRS["SymbolReaderService<br/>readBySignature (language-agnostic)"]
        FVR["FileViewRegistry<br/>mime → provider"]
        REG["ProjectRegistry:<br/>HubProjectRegistry (dirs, runtime)"]
        SCR2["SearchCapabilitiesRegistry<br/>+ JavaSearchCapabilitiesProvider"]
        LPR2["LanguagePackRegistry<br/>plugin packs: grep MIME filter<br/>+ retriever view"]
    end
    subgraph hub ["hub package — @ConditionalOnProperty prjxp.hub.enabled"]
        POLL["ImportPoller<br/>5s: tars + prjxp.yaml markers<br/>exclude names   max depth"]
        TAR["TarExtractor<br/>2GB/4GB/100k limits   zip-slip guard"]
        ORCH["PipelineOrchestrator<br/>single FIFO worker:<br/>chunk → scoped reset+embed"]
        LIFE["ProjectLifecycleService<br/>importing→chunking→embedding→ready/failed"]
        HPC["HubProjectsController<br/>GET/DELETE /prjxp/projects   POST reindex"]
        UI["static web UI<br/>index.html + component.js"]
    end

    MAIN --> mcp & rest & core
    TOOL --> VSS & GSS & RS & SRS & REG
    GSS --> LPR2
    rest --> core
    hub --> ORCH
    POLL --> TAR --> ORCH
    ORCH --> LIFE
    HPC --> REG
```

- `McpServer` scans the **whole** `de.spraener.prjxp` root — this is how all module beans
  (chunkers, retrievers, readers, the Lucene store) become visible in one process.
- Bean-name discipline: CLI runners are named `chunoRun`/`tibedRun` and gated by
  `prjxp.hub.enabled` (active only when the hub is disabled; the hub runs the pipeline in-process).
- `SourceTypeFilter` translates `sourceType=code|docs` into a MIME filter and derives the
  boundary from the language packs: a MIME type is code exactly when a pack claims it,
  everything else is prose. A fixed list here hid whole documentation projects from
  `sourceType=docs` (`text/plain` was "code") and had to be edited per new document format.
- `DocPipePipelineListener` runs documentation generation after a finished root run when the
  project has `.dp/` configuration. Before it starts it checks every required stereotype
  against `KIChatProvider.unavailabilityReason(...)`: a missing chat model (or an unresolved
  `${...}` placeholder) skips DocPipe with **one** warning, leaves the reindex status alone
  and lets the project reach `READY`/`COMPLETE` — previously every document failed and the
  project stayed in the `DOCPIPE` phase.
- `GithubImporter` / `HubProjectsController` pre-fill a new project's `chunoWhiteList` from
  `LanguagePackRegistry.defaultChunoWhiteList()`, so an import indexes every file type the
  host can actually chunk instead of only `java,ts`.
- **Setup & lifecycle:** the setup wizard (`SetupController`, `SetupPersistenceService`)
  persists `application.yaml` / `.env` (GitHub PAT in `.env` only, referenced via
  `${PRJXP_HUB_GITHUB_PAT}`), discovers embedding models through
  `EmbeddingModelDiscoveryService` (Ollama `/api/tags`, OpenAI-compatible `/v1/models`),
  and can restart the hub (`HubRestartService` / `HubLifecycleController`) so saved values
  take effect. `DistUiController` serves the bundled Angular UI under `/prjxp/**` only when
  `--prjxp.ui.dist-dir` is set (distHub distribution); Docker serves the UI via the
  `prjxp-frontend` container.

### 5.2.7 docpipe

```mermaid
flowchart LR
    MAIN["DocPipeCliApp<br/>dotenv → Spring"]
    ARGS["DocPipeArgsParser"]
    RUN["DocPipeRunner<br/>jobs → tasks   fixed pool (maxthreads 5)<br/>SEVERE errors → exit 1"]
    subgraph cfg ["config package"]
        JOBS["JobCreationService<br/>.dp/documents.json → DPJob"]
        DOT["DotDPFilesService   EnvResolver"]
    end
    subgraph content ["content package"]
        CCS["ContentCreationService<br/>resolve → LLM → filter → sink"]
        FILT["ContentFilter   NoSurroundingCodeBlock<br/>update-required controller"]
    end
    subgraph prompt ["prompt package — Handlebars helpers"]
        PRS["PromptResolvingService<br/>registers all TemplateResolvers as helpers"]
        GR["gr → GRPromptEnrichment"]
        SD["source-dump   source-skeleton<br/>(skeletonizers via packs,<br/>e.g. lp-visualbasic)"]
        GRO["groovy → ScriptCompileService"]
        URL["url   current-file resolvers"]
        MCP["mcp-project resolver<br/>(project context for MCP tools)"]
    end
    subgraph io ["io package"]
        SINK["OutputSink / FileOutputSink<br/>+ OutputSinkFactory"]
    end
    LLM["KIChatProvider (prjxp-common)"]

    MAIN --> ARGS --> RUN
    RUN --> cfg & content
    CCS --> prompt & LLM & io
```

`runForProject(ProjectDefinition)` is the hub entry point: unlike the CLI `run(cfg)` it never
calls `System.exit`, always writes the manifest (partial results included) and reports
failures as a `DocPipeRunException`. The hub's `DocPipePipelineListener` owns the outcome and
gates the run on model availability (see 5.2.6 and D21).

### 5.2.8 External language packs

All eight external packs follow the same **plugin** pattern: a standalone Gradle build
(not part of the root build) against `prjxp-common` (published to Maven local,
`compileOnly`) that ships one fat JAR (`lp-<x>-plugin.jar`) into `./language-packs`. Each
pack is loaded into an isolating class loader and provides everything the host contract
allows: a `LanguagePack` SPI implementation bundling a chunker, a file-view provider, a
retriever (+`bind()`) and a `codeGraph()` builder. The JAR **never bundles**
`de.spraener.prjxp.common.**` or `org.slf4j.**` (the host provides them parent-first; a
bundled copy would break class identity and the plugin is rejected at load).

| Pack | Jar | Chunker | Graph builder | Individual specifics |
|---|---|---|---|---|
| **C#** (`lp-csharp`) | `lp-csharp-plugin.jar` | `CSharpCodeChunker` — ANTLR walk over the Roslyn-derived `CSharp.g4` | `CSharpCodeGraphBuilder` (AST-based) | `csharp_code_section` metadata; symbol metadata; `graph_node` on type + member chunks; `CSharpMemberIds` keeps chunk id == node id |
| **GDScript** (`lp-gdscript`) | `lp-gdscript-plugin.jar` | `GdscriptCodeChunker` — line/indentation-based (shared `GdscriptStructureScanner`) | `GdscriptCodeGraphBuilder` (line-based) | `header`/`fields`/`func`/`funcDoc`/`misc` sections; `graph_node` on `header` + `func` chunks |
| **Visual Basic** (`lp-visualbasic`) | `lp-visualbasic-plugin.jar` | `VisualBasicCodeChunker` — line/regex-based | `VisualBasicCodeGraphBuilder` (line/regex-based) | case-insensitive member matching; overload suffix ids (`.overloadN`); `graph_node` on `classFrame` + `method` chunks |
| **TypeScript** (`lp-typescript`) | `lp-typescript-plugin.jar` | `TypeScriptCodeChunker` — regex-based (shared `syntax` scanner) | `TypeScriptCodeGraphBuilder` (line/regex-based) | shared `syntax` package scanner; `graph_node` stamping; 5-stage `CALL` resolution; semantic node = `classFrame` |
| **COBOL** (`lp-cobol`) | `lp-cobol-plugin.jar` | `CobolCodeChunker` — fixed/free reader, structure scanner; programs, paragraphs, records, copybooks, CICS BMS mapsets (`.bms`) | `CobolCodeGraphBuilder` | static, precision-first `CALL`/`XCTL`/`LINK` resolution (literal, single-literal `MOVE`, JCL `SET`); retriever, file view, skeletonizer; semantic node = `program` |
| **JCL** (`lp-jcl`) | `lp-jcl-plugin.jar` | `JclCodeChunker` — continuation and label-less statements; job/step units | `JclCodeGraphBuilder` | symbolic `SET` resolution in the job/proc scope; retriever, file view, skeletonizer; semantic node = `job` |
| **PL/I** (`lp-pl1`) | `lp-pl1-plugin.jar` | `PliCodeChunker` — statement reader (block comments, `*PROCESS`), nested procedures/labels | `PliCodeGraphBuilder` | retriever, file view, skeletonizer; semantic node = `procedure` |
| **Mathematics** (`lp-mathematics`) | `lp-mathematics-plugin.jar` | prose chunker for `.tex` | — (prose pack, `prose() = true`) | chunker only; kept on the documentation side of `sourceType=code\|docs` |

Each pack also declares its chunkable extensions via `LanguagePack#fileExtensions()`
(`cs`; `gd`; `vb`, `bas`, `cls`, `frm`; `ts`; `cbl`, `cob`, `cpy`, `bms`; `jcl`, `prc`,
`proc`; `pli`, `pl1`; `tex`). The host unions them with the built-in Java pack (`java`)
to pre-fill a new project's whitelist (current full list:
`bas,bms,cbl,cob,cpy,cs,frm,gd,java,jcl,pl1,pli,prc,proc,tex,ts,vb`); the list must be
kept in sync with the pack's chunker `matches(...)` predicates.

**Semantic graph participation:** every code pack overrides
`isSemanticGraphNode(mimeType, metadata)` and selects only its frame-level section
(see § 5.2.4 and the plug-in guide); the default is `false` so a new pack must opt in
deliberately. **Resolution limits (COBOL/JCL):** symbol targets are resolved statically
from literals, a single-literal `MOVE` of the same identifier, or a literal JCL `SET` in
the same job/proc scope; dynamic program dispatch produces no edge.

**C# in detail** (the reference pack):

| Part | Class | Responsibility |
|---|---|---|
| Pack | `CSharpLanguagePack` | `language()="csharp"`, `mimeType()="text/x-csharp-code"`, `fileExtensions()={cs}`, chunker, retriever (+`bind()`), file-view provider, `codeGraph()` |
| Chunker | `CSharpCodeChunker` | ANTLR walk over the Roslyn-derived `CSharp.g4`; section metadata `csharp_code_section` (`usings`, `typeFrame`, `method`, `constructor`, `field`, `property`, `event`, `indexer`, `enumConstants`, `typeDoc`, `methodDoc`, `rawFile`); stamps `graph_node` on type and member chunks |
| Id helper | `CSharpMemberIds` | single source of truth for the parameter-list text, so **chunk id and graph node id stay byte-identical** (`Namespace.Type.Method(int a, int b)`) |
| Graph builder | `CSharpCodeGraphBuilder` | type and method/ctor nodes, `CONTAINS` plus resolved structural edges and precision-first `CALL`; project-wide index (`simpleName → FQNs`, method index, field/property types, first base type, interface set) |
| Retriever / reader | `CSharpRetriever`, `CSharpFileViewProvider` | C#-specific parent enrichment and file rendering |

**Deliberate v1 limits (C#):** fields, properties, events and indexers are edge *sources*
but get no node of their own (their chunks still carry `graph_node`, which then points to
a non-existent node); `var`, call chains, extension methods and LINQ produce no `CALL`
edge; delegates are modelled as types; parser recovery on unsupported syntax (`out`
arguments, nested generics `>>`, nullable generic arguments, discards) can attach the
remaining members of a file to the namespace instead of their class.

## 5.3 Level 3 — Selected Deep Dives

### 5.3.1 `PxChunk` (prjxp-common) — the universal data contract

```java
class PxChunk {
    String id;              // logical identity — shared by all parts of a split unit
    String mimeType;        // text/x-java-code, text/x-typescript-code, …
    String file;            // rootDir-relative path with leading slash (/src/Foo.java)
    String parent;          // id of the containing unit (tree edge)
    int part, total;        // split position / number of parts
    String fromLine, toLine;// 0-based line coordinates in the original file
    int size, overlap;      // content length / splitter overlap used
    String embeddingPrefix; // prepended to embedded text (e.g. "pkg ClassName")
    String project;         // owning project — stamped at embed time (multi-project)
    Map<String,String> metadata;  // pxchunk_* system keys + typed unit roles (java_code_section, symbol_*)
    String content;         // the actual text fragment
}
```

Static helpers: `create(Consumer…)` (fluent builder), `fromContentAndMap` /
`metadataAsMap` (flat metadata ↔ object mapping for JSONL/Lucene), `combine(List)`
(sort by part, overlap-aware unsplit → original unit).

### 5.3.2 `LuceneEmbeddingStore.search` — the retrieval core path

1. Embed question (or receive query embedding) → `KnnFloatVectorQuery` on the vector field.
2. Optional metadata filter (LangChain4j `Filter` → Lucene `BooleanQuery`, via
   `LuceneFilterConverter`).
3. `TopDocs` → stored fields → `TextSegment`s with metadata → `EmbeddingSearchResult`.
4. Concurrency: lazy open under write lock; searches via `SearcherManager` (shared,
   released after use); stale zero-byte `write.lock` is deleted and retried once.

### 5.3.3 `GRPromptEnrichment` — the fallback loop

```
do:
    hits = dao.searchVector(prompt, window=max(20,50)) filtered by minScore
    context = Σ over retrievers: buildPromptForFindings(hits)   // global budget 60k
    valid = contextValidators(context)                          // veto system
while !valid:
    if maxResult < 16: maxResult += 2
    else: minScore = floor((minScore - ε) / 0.05) * 0.05       // grid snap
    if minScore < 0.5: abort → "Es konnte kein valider Kontext erstellt werden"
```

The effective threshold + fallback round count is reported to the caller (transparency).

### 5.3.4 Hub pipeline worker (mcp-server)

Single daemon thread `prjxp-pipeline` (FIFO). Per project:
`register (IMPORTING) → ChunkProcess.executeForProject → scoped reset + EmbeddingService.executeForProject → READY`
(or `FAILED`). Enqueue is idempotent per name; a re-import *supersedes* the in-flight run.
On startup, projects whose chunks are already in the index go straight to `READY` (self-heal).

After a root run the same thread invokes the pipeline listeners. `DocPipePipelineListener`
may append a **document-embedding retrigger** (chunk the manifest's markdown, file-scoped
reset, additive embed) before the chain ends. It only does so when every required `.dp`
stereotype has a usable chat model; otherwise DocPipe is skipped non-fatally and the root
run completes normally.
