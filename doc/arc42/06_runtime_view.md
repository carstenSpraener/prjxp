# 6. Runtime View

## 6.1 Scenario: Single-Project Pipeline (chunk → embed → hub)

The canonical flow, driven by the `./prjxp <project> mcp` control script (Docker) or the
individual CLI apps.

```mermaid
sequenceDiagram
    participant U as User (./prjxp script)
    participant CN as chunk-norris
    participant FS as File system (project dir)
    participant TB as tibed
    participant EMB as Embedding provider (HTTP)
    participant IDX as Lucene index (.prjxp-data/lucene-index)
    participant MS as mcp-server

    U->>CN: run (mode chunk)
    Note over CN: language pack plugins loaded at startup<br/>(./language-packs, own class loaders)
    CN->>FS: walk project tree
    loop per file
        CN->>CN: vetoes (excludeDirNames/excludePaths,<br/>target/build artifacts, size, hidden, image, whitelist;<br/>lifted by sourceDirNames/sourcePaths)
        CN->>CN: select chunker(s) via SPI + pack brokers, chunk (parallel)
    end
    CN->>FS: write px-chunks.jsonl (± encrypted)

    U->>TB: run (mode embed, STORE)
    TB->>FS: read px-chunks.jsonl in batches (tibedBatchSize)
    opt tibedResetStore=true
        TB->>IDX: removeAll(project = X)   % scoped reset (shared index)
    end
    loop per batch
        TB->>TB: skip chunks already embedded (StoreIdChecker)
        TB->>EMB: embed(batch)  % HTTP, OpenAI-compatible/Ollama
        EMB-->>TB: vectors
        TB->>IDX: addAll(vectors + pxchunk_* metadata, project stamp)
    end

    U->>MS: run (mode hub) on :7007
    Note over MS: LuceneStoreAutoConfiguration wires store + DAOs;<br/>MCP endpoint /mcp live
```

**Particularities:** stages are decoupled by the JSONL file — each can be re-run
independently; the control script skips chunking if `px-chunks.jsonl` exists and skips
embedding if `.prjxp-data` has content (use `clean` to force a full re-index).

## 6.2 Scenario: MCP Query — the Three-Level Search Ladder

```mermaid
sequenceDiagram
    participant AI as LLM (opencode / Copilot)
    participant MS as mcp-server (/mcp)
    participant REG as ProjectRegistry
    participant GR as golden-retriever (GRPromptEnrichment)
    participant DAO as LucenePxChunkDao
    participant IDX as Lucene index

    AI->>MS: vectorSearch("How does the veto system work?", project, similarity=0.85)
    MS->>REG: ensureSearchable(project)  % explicit error for unknown projects
    MS->>GR: enrich(project, question, …)
    GR->>DAO: searchVector(question, window 50)
    DAO->>IDX: KNN query + project filter
    IDX-->>DAO: scored chunks
    GR->>GR: group hits → Forest of Trees (parent links)<br/>rank trees · enrich (frame+methods+javadoc)<br/>vetoes/validators · content budgets
    GR-->>MS: context (≤ 60k chars) + fallback info
    MS-->>AI: enriched context

    AI->>MS: grep("public boolean shouldVeto", project)
    MS->>DAO: searchFullText (TermQuery MUST + filters, limit ≤ 100)
    DAO-->>AI: SearchHits (hit chunks include complete method bodies)

    AI->>MS: readFile("src/.../VetoRegistry.java", project, offset?, limit?)
    MS->>DAO: searchByIndex(file=…)  % uncapped exact lookup
    DAO-->>MS: all chunks of the file
    MS->>MS: JavaFileViewProvider.render (frame + splice methods/docs by line coords)<br/>page (offset/limit) · cap 100k chars
    MS-->>AI: FileView (content, truncated, totalLines, chunkCount, …)

    AI->>MS: readBySignature("shouldVeto", container?, project)   % language-agnostic (Java, C#, …)
    MS->>DAO: searchByIndex(symbol_name=…, symbol_type=…)
    DAO-->>AI: up to 10 full MethodViews (javadoc + body) + remainingFqns
```

**Particularities:** `vectorSearch` returns *skeletons* for non-hit methods by design —
the tool description steers the LLM to `grep`/`readBySignature` for full bodies and
`readFile` for whole files. All levels share the unified `SearchHit` format.

## 6.3 Scenario: Hub — Tar Import (one container, many projects)

```mermaid
sequenceDiagram
    participant OP as Operator
    participant IMP as /import (bind mount)
    participant POLL as ImportPoller (5s)
    participant TAR as TarExtractor
    participant REG as HubProjectRegistry
    participant ORCH as PipelineOrchestrator (FIFO worker)
    participant CN as ChunkProcess (in-process)
    participant TB as EmbeddingService (in-process)
    participant IDX as shared Lucene index (/data)

    OP->>IMP: drop my-project.tar
    POLL->>IMP: poll → new archive
    POLL->>TAR: extract (limits 2GB/4GB/100k, zip-slip/symlink guard)
    TAR-->>REG: registerProject(name, /projects/my-project)  % status IMPORTING
    REG->>REG: parse prjxp.yaml (or defaults) · register LucenePxChunkDao
    POLL->>ORCH: onImported → enqueue (supersedes in-flight run of same name)
    ORCH->>CN: executeForProject(def)            % status CHUNKING
    CN-->>ORCH: JSONL (hub-managed area)
    ORCH->>TB: executeForProject(def, sharedStore)  % status EMBEDDING
    TB->>IDX: scoped reset (project) + embed batches
    ORCH->>IDX: semantic graph (kNN + Leiden) + TF-IDF signatures  % status ENRICHING, progress resets to 0
    ORCH-->>REG: status READY   % now listed by listProjects / web UI / MCP
    Note over ORCH: failure → status FAILED (error message);<br/>deregistration mid-run wipes what was written
```

**Particularities:** the Lucene index allows one writer → all projects' pipelines run on
a **single FIFO worker** (serialized, never parallel). Re-importing an existing name
replaces it (old data wiped first). Failed archives are renamed `*.tar.failed` (no retry).
Each project is embedded with its own resolved embedding profile (`index-meta-<project>.json`
records the model); the reindex bar is **per phase** — `ENRICHING` restarts at 0 % after the
import reached 100 %. During `ENRICHING` the semantic graph asks every `LanguagePack`
claiming a chunk's MIME whether the chunk is a node (`isSemanticGraphNode`; fallback
`SourceMimes.DOC_MIMES` only when no pack claims the MIME), drops same-logical-id
neighbours and boilerplate chunks, keeps only doc↔code edges, then runs Leiden clustering
and incoming graph-neighbour scoring.

## 6.4 Scenario: Hub — Live Project via Marker File

```mermaid
sequenceDiagram
    participant DEV as Developer (live tree, bind-mounted at /import)
    participant POLL as ImportPoller
    participant REG as HubProjectRegistry
    participant ORCH as PipelineOrchestrator

    DEV->>DEV: touch prjxp.yaml   % marker = per-project config
    POLL->>POLL: recursive scan (exclude dir names, max depth 8,<br/>.prjxp-exclude wins)
    POLL->>REG: registerProject(name, liveDir, kind=LIVE)
    Note over REG: JSONL output redirected to /data/chunks/{name}.jsonl<br/>(hub never writes into the live tree)
    POLL->>ORCH: enqueue → chunk + embed from live sources → READY

    DEV->>DEV: code changes
    DEV->>REG: POST /prjxp/projects/{name}/reindex   % or delete marker to remove
    REG->>ORCH: enqueue → re-chunk + scoped reset + embed → READY
```

## 6.5 Scenario: External Embedding (offline transfer, machine A → B)

For projects that must not leave the premises unencrypted, or where embedding hardware
lives elsewhere:

```mermaid
sequenceDiagram
    participant A as Machine A (chunk-norris, tibed EXPORT)
    participant TR as transfer file (embedding.jsonl)
    participant B as Machine B (tibed IMPORT, GPU/TEI)

    A->>A: chunk → px-chunks.jsonl
    A->>TR: EXPORT mode: read chunks, embed? no —<br/>write records with content (AES-256-GCM if password resolvable)
    Note over TR: password from PRJXP_TRANSFER_PASSWORD (.env);<br/>AUTO mode: encrypt iff resolvable; explicit mode without password<br/>generates one and prints it (twice: start + end of run)
    TR->>B: manual transfer (USB, SFTP, …)
    B->>B: IMPORT mode: decrypt → embed via local model → write embedding.jsonl (± encrypted)
    B->>A: return transfer
    A->>A: IMPORT into Lucene store (vectors pre-computed)
```

## 6.6 Scenario: DocPipe — Documentation Generation

```mermaid
sequenceDiagram
    participant U as User (./docpipe CLI)
    participant RUN as DocPipeRunner
    participant JOBS as JobCreationService (.dp/documents.json)
    participant PRS as PromptResolvingService (Handlebars)
    participant GR as golden-retriever (gr helper)
    participant LLM as KIChatProvider → McPEnablingKIChatDecorator
    participant MCP as prjxp MCP server (HTTP :7007/mcp)
    participant OUT as OutputSink (file)

    U->>RUN: run(activeProject)
    RUN->>JOBS: read jobs → ContentCreationTasks (parallel, pool of 5)
    loop per task
        RUN->>PRS: resolve template (.dp/*.hbt)
        PRS->>GR: {{#gr prj="…"}} … {{/gr}} → enriched project context
        PRS->>PRS: source-dump / source-skeleton / groovy / url helpers
        PRS->>PRS: {{mcp-project project="…"}} → project context hint
        PRS-->>RUN: final prompt (optionally stored via store-prompt)
        RUN->>LLM: chat(prompt)   % model selected by stereotype (e.g. "javadoc")
        Note over LLM: McPEnablingKIChatDecorator runs<br/>AiServices tool loop internally
        LLM->>MCP: vectorSearch / grep / readFile / readBySignature<br/>(if LLM decides tools are needed)
        MCP-->>LLM: tool results
        LLM-->>RUN: final answer string (after 0..N tool iterations)
        RUN->>OUT: write outputFile (± postscript)
    end
    Note over RUN: any SEVERE log message → summary + exit code 1
```

**Particularities:** The `McPEnablingKIChatDecorator` wraps the base `KIChat` in a
LangChain4j `AiServices` agent with MCP tools. The LLM decides autonomously whether to
use tools (based on the system prompt and user question). The `mcp-project` Handlebars
helper injects project context into the prompt so the LLM knows which embedded project to
query. MCP servers are configured globally in `PrjXPConfig.mcpServers[]` with `type: "http"`,
`url`, and optional `defaultProject`. The tool loop is transparent to docpipe — the outer
contract remains `String chat(String)`.

**Hub-side variant (in-process).** The hub runs DocPipe **after** a finished root pipeline
run, on the same `prjxp-pipeline` thread, when the project has `.dp/` configuration:

1. **Preflight** — `DocPipePipelineListener` collects the stereotypes of all jobs and asks
   `KIChatProvider.unavailabilityReason(...)` for each. If any is missing or its
   `providerUrl`/`modelName` still contains an unresolved `${...}` placeholder, DocPipe is
   skipped with one `WARN` and the project keeps its `READY`/`COMPLETE` state (no `DOCPIPE`
   phase, no per-document failures).
2. **Run** — otherwise the status switches to `DOCPIPE`, `DocPipeRunner.runForProject`
   executes the tasks (manifest always written), and failures are non-fatal.
3. **Retrigger** — if a manifest exists, a document-embedding retrigger chunks the generated
   markdown (`md` added to a *copy* of the whitelist), does a file-scoped reset via
   `docpipe_generated` and embeds additively; the code index stays searchable throughout.

The DocPipe CLI exit-code contract (`SEVERE` → exit 1) is not used in the hub: there the
listener owns the outcome and the project must not be left in a failed documentation phase.

## 6.7 Scenario: Code Graph Build during Chunking

The graph is a by-product of the chunking run — no extra pass, no extra process.

```mermaid
sequenceDiagram
    participant CN as ChunkProcess (chunk-norris)
    participant CO as CodeGraphCoordinator
    participant PB as pack codeGraph() builders (Java, C#, …)
    participant FS as File system (*.graph.json, *.ast-neighbours.json)
    participant CH as post-walk enrichment
    participant MS as mcp-server (graph tools)

    CN->>CO: beginRun(projectRoot, resolved packs)
    CO->>PB: beginRun(projectRoot)  % one per language
    loop per file (same tree walk as chunking)
        CN->>CN: chunk file
        CN->>CO: process(file)
        CO->>PB: process(file) if builder.matches(file)
    end
    CN->>CO: build()
    CO->>PB: build()  % raw graph per language
    CO->>CO: weight per language · merge<br/>multi-language: cluster ids prefixed with language
    CO-->>CN: merged CodeGraph
    CN->>FS: write <jsonl>.graph.json (+ ast-neighbours)
    CN->>CH: post-walk chunks
    CH->>CH: graph_node → leiden_cluster_id / leiden_weight<br/>(type nodes only; method chunks skipped)
    MS->>FS: ProjectGraphStore (lazy, mtime-checked)
```

**Particularities:** node ids are exactly the chunk ids, which is what makes the
`graph_node` stamping work; a builder that throws or returns no nodes simply contributes
nothing (the run continues). Every code pack contributes a builder — Java built-in plus
C#, GDScript, Visual Basic, TypeScript, COBOL, JCL and PL/I via their plugin JARs loaded
from `./language-packs`. Graph artifacts are written next to the JSONL
(`<jsonlBase>.graph.json`), optionally encrypted with the same transfer crypto.
`mcp-server` reads them lazily via `ProjectGraphStore` and serves the `graphFile` /
`graphNode` / `graphCluster*` / `graphSearch` tools; `contentLevel=AGGREGATED` collapses
edges into module/class groups (method ids are reduced to their declaring type).

## 6.8 Scenario: Hub Startup Self-Heal

On `hub` mode startup, the registry re-discovers all project directories (extracted
snapshots + live markers) and for each: if its chunks are already present in the shared
index (`hasMatch(project=…)`), status goes straight to `READY`; otherwise the full
pipeline is enqueued. This makes hub restarts non-destructive and idempotent.
