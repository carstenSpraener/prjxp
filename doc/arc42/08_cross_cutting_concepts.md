# 8. Cross-cutting Concepts

## 8.1 The PxChunk Data Model (and its metadata keys)

`PxChunk` is the single data contract of the whole system — produced by chunk-norris,
serialized to JSONL, stored in Lucene, and consumed by golden-retriever/mcp-server.
(Structure: see [05](05_building_block_view.md) § 5.3.1.)

**System metadata keys** (flat `pxchunk_*` fields, mapped by `PxChunk.metadataAsMap` /
`fromContentAndMap`):

| Key | Meaning |
|---|---|
| `pxchunk_id` | logical identity (shared by split parts) |
| `pxchunk_mimeType` | content type (`text/x-java-code`, …) |
| `pxchunk_file` | rootDir-relative path with leading slash |
| `pxchunk_parent` | id of the containing unit (tree edge) |
| `pxchunk_part` / `pxchunk_total` | split position / part count |
| `pxchunk_fromLine` / `pxchunk_toLine` | 0-based line coordinates |
| `pxchunk_size` / `pxchunk_overlap` | splitter parameters used |
| `pxchunk_embedding_prefix` | text prepended to the embedded content (disambiguation) |
| `pxchunk_project` | owning project name — **the multi-project separator** |

**Typed unit-role metadata** (written by chunkers, read by retrievers/readers):
`java_code_section` (`imports|method|methodDoc|classFrame|…`), `typescript_code_section`,
`visualbasic_code_section` (plugin chunker), `csharp_code_section` (plugin chunker:
`typeFrame|method|methodDoc|field|property|event|indexer|usings|…`), the legacy pack keys
`cobol_code_section` (`program|paragraph|record|…`), `jcl_code_section` (`job|step|…`) and
`pl1_code_section` (`procedure|label|header|…`), and the symbol keys from `SymbolMetadata`:
`symbol_fqn`, `symbol_name`, `symbol_type`, `symbol_container_fqn`,
`symbol_signature_hash` (SHA-256 of the declaration — overload-safe).

**Graph metadata** (`GraphMetadata`): `graph_node` — the graph node id of the chunk, which
is identical to the chunk's logical id; `leiden_cluster_id` / `leiden_weight` — written by
the host in post-walk enrichment, **type-level chunks only** (method chunks are skipped on
purpose); `semantic_node_id` / `semantic_cluster_id` — written by tibed's semantic-graph
enrichment for chunks selected by `LanguagePack#isSemanticGraphNode`. A chunk of a
language without `codeGraph()` carries none of the code-graph keys.

Any other metadata key is stored under `pxchunk_metadata.<key>` in the index.

## 8.2 JSONL as the Pipeline Transfer Format

- One `PxChunk` per line; streamable (line-by-line read/write), pipe-able, diff-able.
- `PxChunkFromJsonLReader` reads it in **batches** (`tibedBatchSize`, per project).
- Optional **encryption at rest/transfer**: `TransferCrypto` (AES-256-GCM, key derived
  via PBKDF2WithHmacSHA256). Modes: `AUTO` (encrypt iff a password is resolvable from
  `PRJXP_TRANSFER_PASSWORD`), explicit on/off; an explicitly-encrypted run without a
  password generates one and prints it at start **and** end of the run.

## 8.3 Configuration Layering (three levels)

| Level | File / Source | Scope | Examples |
|---|---|---|---|
| 1. Application | `application.yaml` (Spring, prefix `prjxp`) + `.env` (dotenv-java via `DotEnvEnvironmentPostProcessor`) | whole process | embedding default endpoint/model, Lucene path/dimension, chat models, MCP CORS, hub properties (`prjxp.hub.*`), semantic graph (`prjxp.semanticGraph.gamma/threshold/k/require-mutual/boilerplate-min-files`), **MCP servers** (`prjxp.mcp-servers[]`: `type: "stdio"` or `"http"`, `url`, `defaultProject`) |
| 2. Project | `prjxp.yaml` marker (or `projects[]` in application.yaml) | one project | `name`, `rootDir`, `jsonlFile`, `chunoWhiteList` (comma-separated; a **new** project defaults to the union of all loaded packs' `LanguagePack#fileExtensions()` — with the shipped packs `bas,bms,cbl,cob,cpy,cs,frm,gd,java,jcl,pl1,pli,prc,proc,tex,ts,vb` — and falls back to `java,ts` when no pack declares extensions), `tibedBatchSize` (32), `tibedResetStore`, and the embedding overrides `embeddingModel`, `embeddingType`, `embeddingApiBaseURL`, `embeddingApiKey`, `embeddingDimension`, `embeddingTimeout`, `embeddingQueryPrompt` (`null`/omitted = inherit level 1, `""` = explicitly no query prefix) |
| 3. Component | `@Value` properties | one component | `prjxp.java.chunksize/overlap`, `prjxp.text.chunksize/minchunksize`, `prjxp.gldrtrvr.maxcontentlength/vector-window/totalcontentlength`, `chunknorris.veto.maxsize`, `prjxp.reader-max-output-chars`, `prjxp.docpipe.maxthreads` |

Fallback: with no project configured, a synthetic **`cwd`** project (rootDir `.`,
whitelist `java,ts`) is created — the "just works" default.

## 8.4 File Selection (directory names, path globs, vetoes)

Every walk (`ChunkProcess.executeForProject`, live update, graph builder) evaluates the same
`@ChunkVeto` chain **per file** — there is no directory pruning, so a veto deep below an
excluded directory still gets the chance to lift it. Two rules decide whether a file is
ingested at all:

| Rule | Source | Matching | Lifted by |
|---|---|---|---|
| Excluded directory names | `excludeDirNames` (default: vendor/VCS/build/IDE names, incl. `target`, `build`) | any path segment, case-insensitive | `sourceDirNames`, `sourcePaths` |
| Build artifacts | `StandardVetos.isBuildArtifact` (`target`, `build`, hard-coded) | positional segment scan | `sourceDirNames`, `sourcePaths` |

The segment scan is **monotonic**: entering a source directory makes the rest of the path sacred
(`src/.../target/CodeTarget.java` is source), while a source tree *below* build output
(`build/generated/src/Foo.java`) is vetoed at `build` and never reaches its `src`.

Name matching alone cannot express "generated sources are source code" — the veto fires at
`target` before `generated-sources` is seen, and adding `target` to `sourceDirNames` would
sacrifice the whole build directory. Two declared **path glob** lists close that gap. Both are
project-relative, `/`-separated and anchored at the project root (`**` crosses directories, so a
submodule needs `**/target/...`):

- `excludePaths` — explicit exclusions (`BOLibrary/**/test/**`, `BODefinition/data/**`).
  Applies everywhere, even inside a source tree.
- `sourcePaths` — explicit source trees (`target/generated-sources/**`). Lifts only the two rules
  above; size/hidden/image/whitelist vetos still apply, and an `excludePaths` match wins
  (they are separate `@ChunkVeto`s, combined with `anyMatch`).

Glob matching follows the file system the process runs on (`PathGlobs`): case-insensitive on
Windows, case-sensitive on Linux/macOS. Directory *names* stay case-insensitive on every platform.

## 8.5 SPI & Annotation-based Extensibility

| Extension point | Mechanism | Example implementations |
|---|---|---|
| Chunker broker | Java `ServiceLoader` (`META-INF/services/de.spraener.chuno.ChunkerBroker`) + classpath scan for `@ChunkNorrisComponent` | `ChunkerFactory` (built-in), third-party JARs drop in |
| Chunker | `@Chunker(fileTypes = PxFileType.…)` on methods (or classes) returning `Stream<PxChunk>` | Java code chunker (built-in), TS/C#/VB/GDScript/COBOL/JCL/PL/I/Mathematics via plugin packs, Markdown, Text, PDF chapter |
| Post-walk chunker | `@PostWalkChunker` (no-arg methods, run after the tree walk) | `JavaDependenciesChunker` (jgrapht project dependency graph) |
| File veto | `@ChunkVeto` on `boolean(Path)` methods, collected by a `BeanPostProcessor` | build artifacts, `excludeDirNames`/`excludePaths`, >1 MB files, hidden files, images, whitelist misses — lifted by `sourceDirNames`/`sourcePaths` |
| File view reader | `FileViewProvider` beans (mime → renderer), registry in mcp-server | Java/Markdown providers + TS/C#/VB/GDScript/COBOL/JCL/PLI via their plugin packs + `GenericFileViewProvider` fallback |
| Chat model supplier | `ChatModelSupplier` beans (`canProvide`/`provide`) | Ollama, OpenAI-compatible, Gemini, LM Studio, Azure |
| Retriever | `RetrieverRegistry` (merged view: pack-provided retrievers + plain `GoldenRetriever` beans) | Java retriever pack, Markdown retriever, plugin retrievers (`lp-typescript`, `lp-csharp`, `lp-visualbasic`, `lp-gdscript`, `lp-cobol`, `lp-jcl`, `lp-pl1`) |
| **Language pack** | **`LanguagePack` Spring beans (built-in) + plugin JARs via `LanguagePackProvider` SPI, loaded into isolating class loaders at startup** | Java chunker + retriever packs (built-in); `lp-typescript`/`lp-visualbasic`/`lp-csharp`/`lp-gdscript`/`lp-cobol`/`lp-jcl`/`lp-pl1`/`lp-mathematics` (external plugins); `fileExtensions()` feeds the default `chunoWhiteList`, `isSemanticGraphNode()` opts into the semantic graph |

**Rule of thumb:** adding a new language = one `LanguagePack` (chunker side + retriever
side) — as a Spring bean for built-in languages, or as a **plugin JAR** in
`./language-packs` for external ones (no core changes, no rebuild of the host; see
[09](09_design_decisions.md) D15).

## 8.6 Multi-Project Separation (one shared index)

- Every chunk is **stamped with its project name at embed time** (`pxchunk_project`).
- `LucenePxChunkDao` scopes *every* query (vector, full-text, index, find-by-id) with
  `pxchunk_project = <project>`; resets are scoped the same way.
- `PxChunkDaoProvider` holds one DAO per project (runtime register/unregister in hub).
- `ProjectRegistry` is the addressing facade: the **hub** registry (`HubProjectRegistry`,
  directory-driven, lifecycle-aware; only `READY` projects are searchable/listed; unknown
  names fail explicitly with the available list).

## 8.7 Content Budgets & Token Economy

Context handed to an LLM is capped at three levels (all configurable):

| Budget | Default | Where |
|---|---|---|
| Per-retriever output | `prjxp.gldrtrvr.maxcontentlength` = 50k chars | prompt session (trees that don't fit are skipped + counted) |
| Global across retrievers | `prjxp.gldrtrvr.totalcontentlength` = 60k chars | `GRPromptEnrichment` (first output always in; later ones only if they fit) |
| Reader output | `prjxp.reader-max-output-chars` = 100k chars | `ReaderService` (`FileView.truncated` flag) |

Skipped trees/retrievers are reported in the output (transparency), and vector search
reports its effective similarity threshold + fallback round count.

## 8.8 Error Handling & Exit Codes

- `PxLogService` collects structured log messages (`PxLogMessage`) with levels; CLI apps
  print a summary of `SEVERE` messages and exit non-zero (docpipe: `System.exit(1)`).
- Chunking is **fault-isolated per file**: parse/conversion errors log a warning and yield
  an empty stream — one broken file never aborts the run.
- Embedding failures are logged **per batch** — the pipeline continues with remaining batches.
- DevTools is excluded from fat JARs specifically to keep error exit codes honest in Docker.

## 8.9 Bean Wiring Discipline (multi-module app)

- `McpServer` uses `@ComponentScan("de.spraener.prjxp")` — all module beans are visible in
  the hub process; other apps scan narrower package sets.
- CLI `CommandLineRunner`s have **unique bean names** (`chunoRun`, `tibedRun`) and are
  gated by `prjxp.hub.enabled` (active only when the hub is disabled) so that libraries on the
  classpath don't start their CLIs in the hub process.
- `spring.main.allow-bean-definition-overriding=true` is set to tolerate the overlapping
  component scans.

## 8.10 Code Graph (typed neighbourhood)

The code graph is an **optional language-pack capability** (`LanguagePack#codeGraph()`),
built during the same walk as the chunks and consumed by the `graph*` MCP tools.

**Contracts**

| Aspect | Rule |
|---|---|
| Builder lifecycle | host-driven: `beginRun(projectRoot)` → `process(file)` for matching files → `build()`; the builder returns the **raw** graph |
| Node identity | node id **==** chunk id (`Namespace.Type`, `Namespace.Type.Method(int a, int b)`) — the host stamps `graph_node` and derives `leiden_cluster_id`/`leiden_weight` from it |
| Weighting | host-side (`CodeGraphCoordinator`): per-language weighting, node dedupe by id (first wins), then merge; only cluster ids are prefixed (`java:c0`) in multi-language projects |
| Artifacts | `<jsonlBase>.graph.json` (nodes + edges) and `<jsonlBase>.ast-neighbours.json`, optionally encrypted like the JSONL |
| Resolution | **precision first**: only project-internal targets with an unambiguous name produce an edge; anything else is dropped (never guessed) |
| Enrichment | `ChunkProcess` stamps Leiden cluster/weight on **type-level** chunks only; method chunks are skipped by design |

**Edge types** (`EdgeType`): `CONTAINS` (type → member), `EXTENDS` (class/record/struct
base, interface → interface), `IMPLEMENTS` (interface targets, enums), `FIELD`, `PARAM`,
`RETURN`, `GENERIC_ARG`, `ANNOTATION`, `CALL` (resolved receiver + arity), `IMPORT`
(reserved for languages that model imports as edges; the C# pack deliberately emits none).
Base-list edges are classified by the **resolved target**, not by position.

**Consumers:** `ProjectGraphStore` loads the artifact per project (mtime-invalidated);
`FileGraphService` resolves a symbol against node ids (exact → suffix, including bare
method names), and serves `contentLevel=FULL` (paged edge lists) or `AGGREGATED`
(edges collapsed to module/class groups; method ids reduced to their declaring type, which
is language-agnostic since both `FQN#method` and `Namespace.Type.Method(params)` are
handled).

**Current coverage:** all eight code languages have a `CodeGraphBuilder` — Java
(built-in `JavaCodeGraphBuilder`) plus the external plugin packs: C# (`lp-csharp`),
GDScript (`lp-gdscript`), Visual Basic (`lp-visualbasic`), TypeScript (`lp-typescript`),
COBOL (`lp-cobol`), JCL (`lp-jcl`) and PL/I (`lp-pl1`). The C# builder is AST-based
(ANTLR over the Roslyn grammar); COBOL has a fixed/free structure scanner; the others are
line/regex-based scanners. The legacy builders resolve `CALL`/`XCTL`/`LINK` targets
statically and precision-first (literal, single-literal `MOVE`, or JCL `SET` in the same
job/proc scope; dynamic dispatch produces no edge). All builders emit `CONTAINS`,
structural edges (`EXTENDS`, `FIELD`, `PARAM`, `RETURN`, …) and precision-first `CALL`
edges; C# and TypeScript additionally emit `GENERIC_ARG`, C# also `ANNOTATION`, and
GDScript also `IMPORT`. Every code pack stamps `graph_node` on its type/member chunks, so
all eight languages appear in graph queries. `lp-mathematics` is a prose pack and ships
no graph builder.

## 8.11 Semantic Graph (documentation ↔ code)

The semantic graph is built by **tibed** after embedding (`SemanticGraphBatch`, hub phase
`ENRICHING`): chunks are nodes, kNN embedding-neighbour similarities become edges
(`prjxp.semanticGraph.*`: threshold, k, requireMutual, gamma), and Leiden assigns
`semantic_cluster_id`. It maps *documentation*, not code structure: edges are kept only
between doc and code nodes (code↔code edges are dropped); code-to-code relations belong
to the code graph (§ 8.10). Edge selection is host policy; **node selection is a language
pack decision**:

| Aspect | Rule |
|---|---|
| Pack opt-in | `LanguagePack#isSemanticGraphNode(mimeType, metadata)` defaults to `false`. A pack that does not override it contributes **no** semantic-graph node. |
| Granularity | frame level per language: Java/TypeScript `classFrame`, COBOL `program`, JCL `job`, PL/I `procedure`; member chunks (methods, paragraphs, steps) stay retrieval targets. |
| Multiple packs per MIME | `LanguagePackRegistry.packsForMime(mime)` returns all packs claiming the MIME (Java is split into a chunker half and a retriever half); the builder combines answers with `anyMatch`. |
| Prose fallback | Only when **no** pack claims the MIME does the host fall back to `SourceMimes.DOC_MIMES` (`text/markdown`, `application/pdf`, `text/plain`). |
| Metadata keys | Raw Lucene field names (`pxchunk_metadata.<key>`); packs use `PxChunk.metadataFieldKey(...)` rather than hard-coding the prefix. |
| Host guards | Same-logical-id neighbours are skipped (a document is not its own neighbour); boilerplate chunks repeated across `boilerplateMinFiles` files are excluded (D20). |

## 8.12 MCP Client Infrastructure (prjxp-common)

`McpClientManager` initializes MCP clients at startup from `PrjXPConfig.mcpServers[]`.
Two transport types are supported:

| Transport | Config `type` | Use case |
|---|---|---|
| **Stdio** (subprocess) | `"stdio"` | Local MCP servers run as child processes (`npx`, `docker run … -i`) |
| **Streamable HTTP** | `"http"` | Remote MCP servers reachable via HTTP (e.g. prjxp's own `mcp-server` on `:7007/mcp`) |

When `KIChatProvider.getByStereotype(...)` is called, the resulting `KIChat` is wrapped
in `McPEnablingKIChatDecorator`, which creates a LangChain4j `AiServices` agent with
`McpToolProvider`. The LLM can then autonomously call MCP tools during `chat(String)`.

**System prompt:** The decorator injects a system message that tells the LLM about available
MCP tools and, if configured, the `defaultProject` name from the MCP server reference:

```
You have access to MCP tools for searching embedded project code.
The active project is: 'prjxp'. Available tools include: vectorSearch, grep, readFile, readBySignature.
Use these tools to gather information before answering the user's question.
```

**Handlebars integration:** docpipe's `mcp-project` resolver (`McpProjectResolver`) lets
prompt templates inject project context explicitly: `{{mcp-project project="prjxp"}}`.

**Configuration example:**
```yaml
prjxp:
  mcp-servers:
    - name: "prjxp-search"
      type: "http"
      url: "${PRJXP_MCP_URL:http://localhost:7007/mcp}"
      defaultProject: "prjxp"
```

**LangChain4j version:** `1.21.0-beta31` (required for `StreamableHttpMcpTransport`;
upgraded from `1.13.0-beta23` which only supported stdio).

**Startup resilience:** `McpClientManager` retries failed servers and `ToolRegistry`
retries pending tool listings on `ApplicationReadyEvent` (logged as `WARN` at init), so a
hub connecting to its own `/mcp` endpoint succeeds once the embedded web server listens.
Optional embedding secrets are tolerated at startup (Ollama ignores the key,
OpenAI-compatible falls back to a placeholder with a warning) so the setup wizard is
always reachable.
