# Changelog

All notable changes to prjxp are documented here. The format is based on
[Keep a Changelog](https://keepachangelog.com/), and the project uses semantic
versioning.

## [0.11.0] — 2026-12-24

### Added

- **Streaming live update.** `PipelineOrchestrator` chunks and embeds incoming files
  in file batches, appends the records to the temp JSONL as it goes, and imports the
  index update in record batches. A first scan over hundreds of thousands of files no
  longer materializes every path, chunk or record in memory, and the progress bar
  advances in both phases.
- **Live-update baseline for upgraded installations.** A project with an existing
  index but no persisted source state (no watermark) now treats the files already in
  the index as its baseline instead of re-embedding the whole project. `LiveUpdateScheduler`
  persists that baseline when a scan finds nothing to do, and a failed first scan
  publishes the already-indexed files (excluding the pending ones) as the retry baseline.
- **`prjxp.semanticGraph.maxNodes`** (default `0` = disabled) — a runtime ceiling counted
  in graph nodes (class frames, norms, prose chunks), not project chunks. Above it the
  enrichment phase is skipped with one warning; the search index stays complete and
  searchable. Memory itself is bounded, so the guard only exists for runs whose wall time
  would be unreasonable.
- **`prjxp.signature.maxChunks`** (default `0` = disabled) — likewise a runtime-only guard
  for the signature pass.
- **`readChunks(project, ids, offset, limit)`** on the MCP tool and the chat schema:
  `offset`/`limit` page a chunk by lines (both 1-based, applied to every requested id).

### Changed

- **Enrichment runs with bounded memory.** The semantic-graph and signature stages no longer
  hold a project's chunks, vectors or term frequencies in the heap. The graph reads node table,
  boilerplate fingerprints, top-k lists, edges and cluster labels as primitives and patches the
  index page by page; the signatures collect only document frequencies and per-cluster terms,
  then recompute the per-chunk keywords document by document. Result unchanged — verified by
  tests that compare against the previous implementation.
- **`readChunks` no longer truncates at 2 000 chars.** The full chunk is returned,
  bounded only by the shared output cap (8 000 chars). When a chunk exceeds the cap,
  the answer names the exact next line offset and any remaining chunk ids, so the
  caller continues instead of guessing.
- **Symbol pointers only for real symbols.** `PointerRenderer` emits
  `readBySignature`/`graphNode` only when the chunk is symbol-addressable — it carries
  `symbol_name`/`symbol_fqn`, a `*_code_section` marker, or a caller-supplied fallback
  node (dependency chunks). A bare `graph_node` (prose packs stamp one for the semantic
  graph) now yields only `readFile`/`readChunks` pointers.
- **`grep` omits `file:line` for synthesized prose views.** For a prose pack with its
  own `FileViewProvider` (e.g. legal XML) the chunk content is synthesized, so
  `fromLine + content line` is not a `readFile` line. Those hits keep their chunk id
  (shown as `[#unit]`) and a note steers the caller to `readChunks`; code hits and plain
  prose keep their anchors.
- **`grep` defaults to `lines` (`ContentLevel.FULL`),** matching what the tool actually
  did; `contentLevel=names` asks for the bare file list. Docs, schemas and the MCP
  parameter description now say so.
- **`LuceneEmbeddingStore.listFilesByProject`/`countFilesByProject` stream** the
  matching documents through a collector instead of paging `TopDocs` in 5 000-document
  steps — no more oversized allocation on large indexes.
- **Live-update interval handling.** A successful live update resets the poll interval
  to the base value (rather than continuing to back off), and a failed one backs off
  immediately instead of waiting for the next cycle.

### Fixed

- **CUDA embed image did not start the router.** `docker/embeddings/entrypoint.sh`
  looked for the upstream wrapper at `/usr/src/entrypoint.sh`, but the CUDA base image
  copies it to `/entrypoint.sh` and sets no working directory. Both paths are accepted
  now.
- **CRLF checkout broke a locally built embed image.** `entrypoint.sh` and the
  Dockerfiles are pinned to LF in `.gitattributes`, and the embed `Dockerfile` strips a
  stray `\r` from the installed entrypoint — otherwise a Windows checkout with
  `core.autocrlf=true` produced `bad interpreter: /usr/bin/env bash\r` and the container
  died before its first log line. `docker/embeddings/README.md` now has a Windows/NVIDIA
  section (WSL 2 backend, driver ≥ CUDA 12.2, Compose V2 for GPU reservations, port
  conflicts).
- **`Project '…' has no embedding meta` was logged on every check.** The warning is
  emitted once per project and reset as soon as a meta file appears.

## [0.10.1] — 2026-12-20

### Added

- **Optional bundled embedding images (`prjxp-embed`).** `docker/embeddings/`
  builds publish `ghcr.io/carstenspraener/prjxp-embed:<tag>-cpu` (multi-arch
  amd64 + arm64) and `<tag>-cuda` (amd64, NVIDIA GPU) via
  `.github/workflows/docker-embed.yml` (`:latest-cpu` / `:latest-cuda` only for
  final tags). Both `bge-m3` and `mxbai-embed-large-v1` weights are downloaded at
  build time from pinned revisions and baked in, so containers run from GHCR
  without further downloads. A small Go gateway exposes `GET /v1/models`,
  `POST /v1/embeddings` (model routing with HF-ID aliases) and `GET /health` on
  port 80 in front of two internal TEI processes. The opt-in Compose overrides
  `docker-compose.embed.yml` (CPU) and `docker-compose.embed-gpu.yml` (NVIDIA
  GPU) add the `embed` service and point the hub at `http://embed/v1`; the
  default external-provider setup is unchanged.
- **TEI `/info` model discovery fallback.** `EmbeddingModelDiscoveryService`
  falls back to `/info` (`served_model_name`, then `model_id`) when
  `/v1/models` answers 404/405, so raw TEI endpoints work in the setup wizard.

### Fixed

- **Startup HTTP 400 from the hub's own MCP client.** `langchain4j-mcp` 1.21
  probes `server/discover`; the compatibility filter answered with a successful
  modern result though the hub only speaks the legacy protocol, so follow-up
  requests (`tools/list`, `subscriptions/listen`) arrived without
  `Mcp-Session-Id` and were rejected with `Unexpected status code: 400`. The
  filter now replies with JSON-RPC error `-32022` and
  `data.supported = ["2025-11-25"]`, making clients negotiate down to the
  session-based `initialize` handshake. The `ApplicationReadyEvent` retries are
  ordered (`McpClientManager` before `ToolRegistry`), and transports of clients
  that fail to initialize are closed.
- **Duplicate store identities in older indexes.** `readAllVectors` now returns
  one document per `(project, id, part)` (preferring production paths over
  test/fixture paths), and the next `upsertAll` removes the stale duplicates
  instead of rejecting the project with `Duplicate semantic node id`.

### Documentation

- New `docker/embeddings/README.md` documents model IDs/aliases, GPU and memory
  requirements, build steps and the query-prefix/threshold presets for both
  models. The README quick start and both Docker guides describe the opt-in
  embed profile; `Docker_Setup_Guide.md` no longer claims the hub image ships a
  TEI server.

## [0.10.0] — 2026-12-18

### Added

- **`GET /api/system/version`** returns the hub build version and build timestamp from
  `META-INF/prjxp-build-info.properties` (written by the new Gradle
  `generateBuildInfo` task). The top bar shows the version and build date next to the
  **Connected** indicator.
- **Legacy host language packs: COBOL, JCL and PL/I.** Three new standalone plugin builds
  (`lp-cobol`, `lp-jcl`, `lp-pl1`) ship the full capability set — chunker, code graph,
  retriever, file view and source skeletonizer — plus the root `buildLp*Plugin` tasks and
  the `buildLegacyPacks` aggregate. COBOL covers fixed/free sources, programs, paragraphs,
  records, copybooks and CICS BMS mapsets with static precision-first `CALL`/`XCTL`/`LINK`
  resolution; JCL covers continuations, label-less statements and symbolic `SET`
  resolution; PL/I covers block comments, `*PROCESS`, nested procedures and labels.
- **Mathematics language pack (`lp-mathematics`).** A standalone prose pack for LaTeX and
  Markdown mathematical texts: it chunks at proof structure (`Definition`, `Satz`,
  `Theorem`, `Lemma`, `Korollar`, `Beweis`) and never splits display-math blocks. `.tex` is
  claimed always, `.md` only opt-in via `prjxp.lp.mathematics.markdown`; the pack ships as
  `lp-mathematics-plugin.jar` in `./language-packs`.
- **Semantic-graph node selection moved into the LanguagePacks.**
  `LanguagePack#isSemanticGraphNode(mimeType, metadata)` (default `false`, so older
  plugin JARs keep loading and contribute no node) replaces tibed's hard-coded
  Java/TypeScript MIME and section checks. `LanguagePackRegistry.packsForMime(mime)`
  returns every pack claiming a MIME and the builder combines their answers with
  `anyMatch`; the prose fallback (`SourceMimes.DOC_MIMES`) applies only when no pack
  claims the MIME. Each code pack selects its frame level (Java/TypeScript `classFrame`,
  COBOL `program`, JCL `job`, PL/I `procedure`); kNN/Leiden settings remain host
  configuration. `tibed` now holds no language knowledge.
- **Language packs advertise their file extensions.** `LanguagePack#fileExtensions()`
  (default empty, so older plugin JARs still load) names what a pack can chunk;
  `LanguagePackRegistry.supportedFileExtensions()` / `defaultChunoWhiteList()` union the
  built-in and plugin packs. A newly created or GitHub-imported project now starts with
  `bas,cls,cs,frm,gd,java,tex,ts,vb` instead of the hard-coded `java,ts` — an import of a
  Godot/C# repository finally indexes its C# and GDScript sources. `java,ts` remains the
  fallback when no pack declares extensions.
- **`GET /api/system/language-packs`** plus a **Language Packs** dashboard section: language,
  MIME type, `code`/`prose` and `built-in`/`plugin` source of every resolved pack.
- **`syncLanguagePacks` Gradle task**; `distHub` depends on it, so a distribution can no
  longer ship plugin JARs compiled against an older `prjxp-common` (the packaged JARs were
  stale and did not contain the new extension API).
- **Per-project embedding models.** `prjxp.embedding.*` is now only the global default; a
  project's `prjxp.yaml` may declare `embeddingModel`, `embeddingType`, `embeddingApiBaseURL`,
  `embeddingApiKey`, `embeddingDimension`, `embeddingTimeout` and `embeddingQueryPrompt`.
  `null`/omitted inherits, `""` means "explicitly no query prefix". Ingest and query paths
  resolve the same `EmbeddingProfile`, so a project's documents and queries share one vector
  space. The project dialog edits the profile; the project card shows the model and warns on
  drift.
- **Index model drift guard.** A successful full build/import writes
  `index-meta-<project>.json` (model, dimension, chunk count) and stamps
  `pxchunk_metadata.embedding_model` on every chunk. A project configured for a different model
  is no longer searched: the hub returns an explicit "full reindex required" error instead of
  comparing vectors from different spaces. Live updates do not write the meta; legacy indexes
  without one only produce a warning.
- **`ENRICHING` reindex phase.** The semantic-graph and signature build now reports its own
  progress: after `IMPORTING` reaches 100 % the status switches to `ENRICHING` and the bar
  restarts at 0 % (kNN search 0–95 %, signatures 95–100 %). The UI shows a phase label next to
  the bar.
- **Semantic graph excludes boilerplate chunks.** Chunks whose whitespace-normalized text is
  identical in at least `prjxp.semanticGraph.boilerplateMinFiles` distinct files (default 3,
  0 disables) are no longer graph nodes. On `godot-docs` this removed 187 preamble chunks in
  4 text groups; the largest clusters are topical again instead of grouping every
  `class_*.rst` by its shared `|virtual|` header. The run log and the
  `semantic-graph-<project>.json` sidecar record the suppression
  (`boilerplateMinFiles`, `boilerplateExcluded`).
- **Visual Basic code graph:** the `lp-visualbasic` plugin now ships a
  `VisualBasicCodeGraphBuilder` — one node per type and per member (ids byte-identical to
  the chunker), structural edges (`EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`) and
  conservatively resolved `CALL` edges. The host's graph-based re-ranking
  (`leiden_cluster_id` / `leiden_weight`) now works for VB chunks.
- The VB scanner is hardened for real-world VB.NET and VBA/VB6 sources (BOM, CRLF, line
  continuations, generic types, `Attribute VB_Name`, `Implements`, `Property` pairs).
- **TypeScript code graph:** the `lp-typescript` plugin now ships a
  `TypeScriptCodeGraphBuilder` — one node per type, member and top-level function
  (ids byte-identical to the chunker), structural edges (`EXTENDS`, `IMPLEMENTS`, `FIELD`,
  `PARAM`, `RETURN`, `GENERIC_ARG`) and conservatively resolved `CALL` edges (five-stage
  precision-first resolution). Every `classFrame`/`method` chunk carries `graph_node`;
  the host's Leiden re-ranking (`leiden_cluster_id` / `leiden_weight`) now works for TS
  chunks via the plugin's `TypeScriptLeidenWeightRankingStrategy`.
- The TS scanner is hardened for real-world sources: `export default class|interface`,
  BOM, multi-line type headers, full member/field modifier syntax (`readonly`, `override`,
  `abstract`, `declare`, `static`, `accessor`, `#private`, `?`, `!`), constructor
  param-properties, rest/destructured params, and robustness against empty/unbalanced/
  cyclic files.

### Changed

- **The setup wizard stores the default GitHub PAT in `.env`, not in `application.yaml`.**
  Following the project-wide secret rule, `prjxp.hub.github-default-pat` now holds only the
  `${PRJXP_HUB_GITHUB_PAT}` reference while the plaintext token lives in the (uncommitted)
  env file. A legacy `v1:` ciphertext is migrated into `.env` on the next GitHub save.
  Per-project `gitToken` values in a project's `prjxp.yaml` remain encrypted with
  `PRJXP_HUB_GITHUB_TOKEN_KEY`.
- Visual Basic is now an external language pack (`lp-visualbasic`); remove the built-in
  VB chunker/retriever/file-view/skeletonizer from the host.
- TypeScript is now an external language pack (`lp-typescript`); the built-in TypeScript
  chunker/retriever/file-view are removed from the host. The built-in code packs are now
  Java only.
- `export default class|interface` is now detected by the TS scanner (additive: new
  frame/method chunks for such declarations; no existing chunk changed). No breaking change.

### Fixed

- **The setup wizard no longer reports a false `CONFIG_OVERRIDDEN` when saving an**
  **embedding configuration whose file still uses camelCase aliases (`apiBaseURL`, …).**
  Two false positives are fixed: alias-normalized keys are compared under their canonical
  name (including nested segments such as `chatModels`), and the override guard now looks
  up deployment sources with the binder's dash-less property names (`apibaseurl`) instead
  of the kebab-case YAML key. The latter previously matched an OS variable like
  `PRJXP_EMBEDDING_API_BASE_URL` that the binder itself ignores, blocking saves even when
  the effective value did not change. A genuinely different deployment override still
  returns `CONFIG_OVERRIDDEN`.
- **`.env` entries bind like real environment variables.** `DotEnvEnvironmentPostProcessor`
  registers the dotenv entries as a `SystemEnvironmentPropertySource` plus a relaxed dotted
  source (below the real environment, above config files), so names such as
  `PRJXP_EMBEDDING_API_BASE_URL` and `${...}` placeholders resolve as expected. The tibed
  classpath default no longer hardcodes an embedding endpoint; it reads
  `EMBEDDING_API_BASE_URL` / `_MODEL_NAME` / `_API_KEY` from the environment.
- **A missing optional secret no longer aborts the hub's startup.** The embedding model was
  built eagerly and resolved `api-key` unconditionally, so an unset `EMBEDDING_API_KEY`
  (e.g. a fresh clone without `.env`) killed the whole application before the setup wizard
  could open. Ollama now ignores the key entirely; OpenAI-compatible endpoints log a warning
  and start with a placeholder, so configuration can always be completed in the UI.
- **The hub's own MCP endpoint is connected after the web server is up.** Its client was
  created during bean initialization, before the embedded server accepted requests: every
  start logged a connection `ERROR` and the MCP tools stayed unavailable for the whole
  process. `McpClientManager` and `ToolRegistry` now retry pending servers/clients on
  `ApplicationReadyEvent` (logged as a warning at init, success afterwards).
- **DocPipe no longer leaves a project stuck in `DOCPIPE`.** If a `.dp` stereotype has no
  configured chat model — or its `providerUrl` still contains an unresolved `${...}`
  placeholder — the hub skips documentation generation with one clear warning and the
  project still reaches `READY`/`COMPLETE`. Previously every document failed individually
  and the project never left the documentation phase. `KIChatProvider` now fails fast with
  an actionable message instead of a `URISyntaxException` deep inside the HTTP client.
- **GitHub clone/update sends the PAT as HTTP Basic (`x-access-token:<PAT>`).** GitHub
  rejects `Authorization: Bearer` for git-over-HTTP; the token still travels out-of-band in
  `http.extraheader` and is persisted only encrypted.
- **The GitHub import dialog fired a second, blank request.** Its output was named `submit`,
  which collides with the native form submit event: the parent handler ran twice, the second
  time with a plain `Event` (no URL), so the server answered `400 Repository URL is required`
  while the first request had already started the clone. The output is now
  `importRequested`, with a regression test.
- **Filtered vector search could return zero hits on the shared index.** A
  `BooleanQuery(kNN MUST, filter FILTER)` collects the globally nearest `k` vectors first and
  drops the non-matching ones afterwards. On a 122k-vector multi-project index those `k` can all
  belong to *other* projects, so a perfectly reasonable query returned no vector hits at all
  (observed on `godot-docs`: `autoload singleton` → 0, `Autoload singleton` → 49). The store now
  widens the kNN traversal with the filter pushed into the query when the filtered result is
  empty. Regression test: `LuceneEmbeddingStoreTest#filteredSearchFindsProjectDocsWhenTheKNearestAllBelongToOtherProjects`.
- **Project dialog edits were reverted every 10 s.** The project list poll yields a fresh
  `ProjectInfo` object, and the dialog's input setter re-patched the reactive form on every
  reference change — silently undoing unsaved edits (for example the "use global embedding
  model" toggle). The form is now patched only when the project name changes.
- **The project dialog could not be scrolled.** It grew past the viewport, so the embedding
  section and the Update/Cancel buttons were unreachable. It is now capped to the viewport with
  a scrolling body, a sticky action bar and a styled `fieldset`.
- **The embedding-model placeholder was a hardcoded model id.** It now comes from the global
  embedding configuration, and unchecking "use global" prefills the currently inherited model.

### Documentation

- **README restructured around purpose and quick start.** The root `README.md` now leads
  with what makes prjxp different, what it is for (and what it is not) and the shortest path
  to a running instance (`docker compose` + setup wizard, with the single-project script and
  `distHub` as alternatives). The module essays and mascot images moved into new module
  READMEs — `chunk-norris`, `tibed`, `golden-retriever`, `prjxp-common`, `lucene-store`
  and `mcp-proxy` — and the docpipe MCP integration moved into `docpipe/README.md`;
  the root only keeps the hub overview image and links the module documentation.

### Breaking

- **TypeScript is no longer built in.** `chunoWhiteList: ts` now requires the
  `lp-typescript-plugin.jar` in `./language-packs` (deploy it like the other plugin JARs);
  without it, `.ts` files are silently dropped. `PxFileType.TYPESCRIPT_CODE` was removed
  from `prjxp-common`.

## [0.9.3] — 2026-11-29

Patch release: 0.9.2 shipped its images, but its `Java CI with Gradle` run failed
because a test JVM was forced into non-headless mode. This release fixes that and
contains the same code as 0.9.2.

### Fixed

- **Tests no longer force `java.awt.headless=false`.** The property was set globally on
  every test JVM; on headless CI runners PDFBox/AWT rendering then tried to reach an X11
  display and failed (`java.awt.AWTError` in `Pdf2ImageConversionAgentTest`, added after
  0.9.1 and therefore first executed on the release merge). The JVM now auto-detects:
  headless on CI, display on developer machines — local behavior is unchanged.

## [0.9.2] — 2026-11-29

C# becomes a first-class graph language: the `lp-csharp` plugin now ships a
`CodeGraphBuilder`, so C# projects get typed structural and call edges, Leiden
clusters and working `graph*` tools — with node ids identical to the chunk ids.
The graph tooling itself was hardened for non-Java id shapes, and the arc42
documentation now describes the code-graph contract.

### Added

- **C# code graph (language pack capability):** the external `lp-csharp` plugin now
  implements `LanguagePack#codeGraph()`. Graph node ids are identical to the chunk ids
  (`Namespace.Type`, `Namespace.Type.Method(int a, int b)`), so the host stamps
  `graph_node` and the Leiden rating directly onto C# chunks. Edges: `CONTAINS`,
  `EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`, `GENERIC_ARG`, `ANNOTATION` and
  precision-first `CALL` (this/base/new/static/typed locals, fields and parameters;
  `var`, call chains, extension methods and LINQ are skipped by design). Usings and
  aliases only aid resolution and emit no `IMPORT` edge.
- **`CSharpMemberIds`** as the single source of truth for parameter-list text, keeping
  chunk ids and graph node ids byte-identical.

### Fixed

- **Base-list edges are classified by the resolved target:** a class whose only base is
  an interface now emits `IMPLEMENTS` instead of `EXTENDS` (on a real corpus: `EXTENDS`
  244 → 206, `IMPLEMENTS` 28 → 66), while interface-to-interface inheritance still stays
  `EXTENDS`.
- **`graphNode` resolves bare method names** (`CloneState`, `foo`) instead of returning
  "node not found", for both Java (`FQN#name(`) and C# (`Type.Name(`) id shapes; overload
  sets still return the candidate list.

### Documentation

- arc42: new cross-cutting section **8.9 Code Graph**, runtime scenario **6.7 Code Graph
  Build during Chunking**, design decision **D16**, a level-2 whitebox for `lp-csharp`,
  plus glossary entries and technical debt TD-11…TD-14 (search capabilities are
  Java-only, id-shape assumptions in graph helpers, C# parse-recovery artifacts, chunks
  without a graph node).
- `doc/LanguagePack_Plugin_Guide.md`: added the **code graph contract** (node id = chunk
  id, `graph_node` stamping, raw graph, precision-first, host-side capabilities).

## [0.9.1] — 2026-11-26

First release that ships prebuilt container images. The setup wizard now
survives container recreation and can be completed end to end, and
`package-info.java` files are indexed as package documentation.

### Added

- **Prebuilt multi-arch images:** `ghcr.io/carstenspraener/prjxp-hub` and
  `ghcr.io/carstenspraener/prjxp-frontend` are published on every `v*` tag for
  `linux/amd64` and `linux/arm64` — `:<tag>` always, `:latest` only for final
  tags. `docker compose` pulls them instead of building locally; the `build:`
  blocks remain as an offline fallback.
- **Package documentation as a chunk type:** `package-info.java` produces one
  whole-file `packageInfo` chunk (the package is parent and embedding prefix)
  instead of falling back to a raw file chunk with a `No value present` warning.
  golden-retriever injects it into the prompt and ranks it just below method
  documentation.
- **Warning for misplaced live projects:** an absolute `rootDir` that differs
  from the project's marker directory is logged at registration, because it
  silently sends chunking to a directory without sources.
- **Full-screen setup wizard:** the top bar, sidebar and heartbeat moved into a
  `ShellComponent`; `/setup` renders outside it and `setupIncompleteGuard`
  redirects any shell route back to the wizard until setup is completed
  (`completed == true` is enough, so "Später konfigurieren" still reaches the
  dashboard; the guard fails open if the status endpoint is unreachable).

### Changed

- **The setup configuration is persisted** as `application.yaml` on the
  `prjxp-hub-config` volume, seeded from the baked-in fallback on first start,
  so `prjxp.setup-completed` survives container recreation — the wizard no
  longer reappears after every `docker compose down`/`up`. The host `.env` is no
  longer bind-mounted read-only, and the wizard's secrets live on the writable
  `prjxp-hub-data` volume.
- **Docker builds run on the native builder architecture** (`$BUILDPLATFORM`):
  only the runtime stage is instantiated per platform, so the arm64 image no
  longer runs the Gradle and Angular builds under QEMU.
- The `./prjxp` control script mounts the project at `/app-source` in hub mode
  as well, so the wizard can persist its config there.
- `prjxp._yaml` drops the derived `rootDir`/`jsonlFile` keys; the marker
  directory is authoritative and the hub redirects live JSONL itself.

### Fixed

- **The embedding compatibility check ignored the embedding prefix.** tibed
  embeds `embeddingPrefix + "\n" + content`, the check embedded the bare
  content, so every index with prefixed chunks (Java class frames, methods,
  enum constants) looked incompatible at cosine ≈ 0.93 and "Test Embedding"
  answered `INDEX_REBUILD_REQUIRED` — even for an index the same model had just
  built.
- **Angular 22 froze the wizard on "Konfiguration wird geladen…"**: the default
  HTTP client uses the fetch backend, which emits outside the Angular zone, and
  components without an explicit strategy now default to `OnPush`. Both are
  pinned back to the zone-based behaviour the app is written for (`withXhr()`,
  `ChangeDetectionStrategy.Eager`).
- Prism `basic` is loaded before `vbnet` (which extends it), so the code viewer
  no longer throws `Cannot set properties of undefined` on page load.
- The Java symbol-type list includes `packageInfo`, so `symbolType` filtering
  and the exhaustive capability test agree again.

## [0.9.0] — 2026-11-25

First release since `v0.8.0-rc1`. The retrieval surface was reworked around fused
ranking, the graph layer gained a cluster view, and the build moved to Gradle 9.

### Added

- **Graphify V2:** `graphCluster` (cluster drill-down) and `graphClusterOverview`
  (architecture map) MCP tools, plus a `contentLevel` knob (`FULL` | `SKELETON` |
  `POINTERS`) that controls how much body a retrieval response carries.
- **Java/semantic knowledge graph:** chunk graph with Leiden clustering, rerank
  weights, and MCP views (`graphNode`, `graphFile`, …).
- **Docs browser:** in-app `/docs` page with tree + markdown rendering
  (`DocsService`/`DocsController`), nginx caching, baked into the hub image.
- **Fused ranking:** reciprocal-rank-fusion core shared by `grep` and
  `vectorSearch`; `vectorSearch` now fuses the semantic channel with an
  exact-token channel.
- **`grep` ranking signals:** match frequency, exact file-name matches, and a
  file-list default (`grep -l` semantics; lines only on request).
- **Live updates:** generatedAt watermark, `LiveUpdateScanner`, and a Web-UI
  update indicator with progress.
- **Model tooling:** `EmbeddingModelSupplier`/`ModelLister`, model test and list
  endpoints, and Test/Read buttons in the model dialogs.
- **AOAI embedding models** (Azure OpenAI) as a first-class provider.
- **GDScript language pack** with host wiring and E2E tests; lossless C#
  `readFile` via `FileViewProvider`.
- **Text fallback chunker:** `DefaultLineBreakTextChunker` plus a text retriever,
  so whitelisted files without a language chunker are indexed instead of being
  dropped.
- Benchmark suite for retrieval quality (grep-ability classes, A/B runs,
  guardrails).

### Changed

- **Gradle 9.9.2** and **Shadow 9.6.1** for all three builds; foojay resolver 1.0.0.
  CI actions refreshed (`checkout@v7`, `setup-java@v6`, `setup-gradle@v6`).
- **Lucene 10.6.0.**
- One tool surface with one short guide and cheap defaults instead of a profile
  switch and five tuning knobs; tool descriptions tightened.
- Pointer-based responses: dependency chunks and text/markdown retrievers emit
  hints instead of full content; `readBySignature` retries a missed symbol.
- The embedding request cap now applies on every model path; the log states what
  the pipeline actually does.
- `listFiles` lists directories like `ls` (trailing slash), sorts before
  limiting, and enumerates path terms instead of scanning documents.
- `prjxp`'s own data directory is excluded from the index.

### Fixed

- **`readBySignature` class-FQN lookup** (known bug in `v0.8.0-rc1`).
- **Empty `projectName` in hub mode** no longer errors with the `'cwd'` quirk.
- **Embedded chunks are immediately searchable** (blocking NRT refresh instead of
  an eventual async refresh).
- **Whitelisted files without a chunker** are no longer silently dropped.
- File-scoped reset for document re-embedding.
- 1-based chunk anchors in `grep` and `readBySignature` line numbers.
- `TermInSetQuery` for `IsIn`/`IsNotIn`, so live updates survive more than 1024
  files.
- `apiKey` is excluded from `toString()` in the configuration classes.

### Removed

- **In-container TEI embedding server.** The `text-embeddings-router` binary was
  already gone from the image; the `SKIP_EMBEDDING_SERVER` switch and the
  `entry.sh` process management around it were dead code. Embeddings are always
  an external OpenAI-compatible endpoint (LM Studio, OpenAI, AOAI, Ollama, TEI).
- `libgomp1` from the runtime image (OpenMP runtime of the removed inference
  engine).
- The amd64-only image constraint and the Apple Silicon Rosetta note — with no
  inference engine in the image, nothing pins it to a CPU architecture.
- The `MixedBredEmbedding` / `MixedBredEmebeddingClient` stubs; `embed()` returned
  `null` and the beans were never injected.

[0.9.1]: https://github.com/carstenSpraener/prjxp/compare/v0.9.0...v0.9.1
[0.9.0]: https://github.com/carstenSpraener/prjxp/compare/v0.8.0-rc1...v0.9.0
