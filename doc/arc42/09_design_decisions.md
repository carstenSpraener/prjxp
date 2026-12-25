# 9. Design Decisions

ADR-style summary of the decisions that shape prjxp (status: all **Accepted**; most are
reflected in code and the phase documents under `doc/Tasks/` and `docs/`).

## D1 — Lucene as the only storage backend

- **Context:** earlier versions supported ChromaDB and MySQL alongside Lucene. Operating
  external DB services contradicted the "self-contained" goal; multi-backend code paths
  complicated every retrieval feature.
- **Decision:** remove all non-Lucene stores (commit "Lucene as the only storage").
  Lucene provides KNN vector search **and** full-text/index search in one file-based index.
- **Consequences:** (+) no DB service, trivial backup (copy a directory), one code path;
  (−) single-writer constraint → serialized hub pipeline; (−) no distributed scale-out
  (accepted: project indexes are small).

## D2 — JSONL as the intermediate pipeline format

- **Context:** chunking and embedding must be decoupled (different machines, different
  hardware profiles) yet stay simple to operate.
- **Decision:** one `PxChunk` per JSON line; streamable, pipe-able, diff-able; optional
  AES-256-GCM encryption for transfer.
- **Consequences:** (+) stages independently re-runnable; offline embedding workflow;
  (−) no schema evolution guarantees — the `PxChunk` contract is versioned with the app.

## D3 — Structural (AST-based) chunking with logical identity

- **Context:** sliding-window chunks destroy code structure; LLM answers about "method X"
  need the *whole* method even if it was split for embedding.
- **Decision:** chunk by language structure (imports, methods+javadoc, class frames);
  every unit gets a stable `id`, split parts share it (`part`/`total`), units link to
  their container via `parent`; `PxChunk.combine()` reassembles exactly.
- **Consequences:** (+) exact reconstruction of methods/classes/files; (−) one chunker per
  language (mitigated by the SPI, D5).

## D4 — Three-level search ladder (DynamicFocusedSearch)

- **Context:** LLM context must stay minimal; a single "search" tool either over- or
  under-delivers.
- **Decision:** stage retrieval — `vectorSearch` (semantic, skeletons by design) →
  `grep` (exact full-text, complete bodies on hit) → `readFile`/`readBySignature`
  (complete source views); unified `SearchHit` response format; tool descriptions steer
  the LLM through the ladder.
- **Consequences:** (+) token economy + precision; (−) more round-trips for deep questions
  (accepted: each level is cheap).

## D5 — SPI + annotation discovery for chunkers & vetoes

- **Context:** the project must support Java, TS, VB, Markdown, PDF, … and third parties
  must be able to add more without forking the core.
- **Decision:** `ServiceLoader` for brokers + classpath scan for `@ChunkNorrisComponent`
  classes with `@Chunker`/`@PostWalkChunker` methods; `@ChunkVeto` collected via
  `BeanPostProcessor`.
- **Consequences:** (+) drop-in JAR extensibility; (−) reflection-based wiring needs
  careful shadow-JAR `mergeServiceFiles()` packaging.

## D6 — Forest of Trees + veto system for context quality

- **Context:** multiple vector hits often refer to *different* classes; naive
  concatenation yields incoherent mega-contexts.
- **Decision:** group hits into trees via `parent` links (a forest), rank each tree,
  enrich per tree (frame + methods + javadoc with dedup), then apply veto/validator
  predicates and content budgets before concatenation.
- **Consequences:** (+) coherent, bounded context; (−) deterministic heuristics can still
  miss intent — mitigated by the fallback iteration and transparency reporting.

## D7 — One Docker image, three modes; hub pipeline in-process

- **Context:** per-project containers are operationally heavy for many projects; separate
  pipeline processes would need IPC and multi-writer index access (impossible in Lucene).
- **Decision:** one image with `entry.sh` modes `chunk|embed|hub`; in hub mode the
  mcp-server process hosts chunk-norris/tibed as beans (CLI runners disabled because they are
  gated on `prjxp.hub.enabled=false`); a single FIFO worker serializes all pipeline runs.
- **Consequences:** (+) one deployment unit, no IPC; (−) pipeline runs are serialized
  (accepted: embedding is I/O-bound on the external model server anyway).

## D8 — Shared index with project stamping (multi-project)

- **Context:** the hub must serve N projects from one index; per-project indexes would
  multiply memory and complicate addressing.
- **Decision:** all projects share one Lucene index; every chunk carries `pxchunk_project`;
  every DAO query is project-scoped; resets are scoped.
- **Consequences:** (+) one index to manage, cheap project add/remove; (−) a bad
  re-embed must never wipe other projects (hence scoped `removeAll`).

## D9 — Embedding prefix for method disambiguation

- **Context:** methods with identical bodies/names in different classes embed to nearly
  identical vectors → wrong-class hits.
- **Decision:** prepend `package ClassName` (the `embeddingPrefix`) to the embedded text
  of method chunks.
- **Consequences:** (+) measurably better class-level separation; (−) slightly longer
  embedded text.

## D10 — External embedding with encrypted transfer (offline workflow)

- **Context:** code may be sensitive; embedding hardware (GPU/TEI) often lives on a
  different machine.
- **Decision:** tibed `EXPORT`/`IMPORT` modes move records (with or without vectors) as
  AES-256-GCM-encrypted JSONL; password via `PRJXP_TRANSFER_PASSWORD`; AUTO mode encrypts
  iff a password is resolvable.
- **Consequences:** (+) code never leaves unencrypted; (−) manual transfer step.

## D11 — Zero manual Javadoc: self-documentation via docpipe (Documentation Paradox)

- **Context:** hand-written docs drift; maintaining them for a fast-moving code base is
  costly.
- **Decision:** no manual Javadoc by design; docpipe generates documentation from the
  project's own index (retrieval + LLM, Handlebars templates in `.dp/`); prjxp dogfoods
  this on itself.
- **Consequences:** (+) docs always reflect current code; (−) generated quality depends on
  retrieval quality and the chosen LLM.

## D12 — Shadow JAR instead of Spring Boot repackage

- **Context:** modules need fat JARs for Docker, but the Boot plugin's repackaging
  conflicted with multi-module shadow builds and metadata merging.
- **Decision:** `application` + shadow plugins; explicit merge/append of Spring metadata
  files (`spring.handlers`, `AutoConfiguration.imports`, …); DevTools excluded.
- **Consequences:** (+) uniform packaging, honest exit codes; (−) every new auto-config
  requires verifying the transform blocks.

## D13 — JaCoCo coverage ratchets (never lowered)

- **Context:** legacy modules had uneven test coverage; regressions were silent.
- **Decision:** per-module line-coverage minimums enforced on `check` (currently
  0.83–0.95 across the core modules and `mcp-proxy`); ratchets may only move up, after
  legacy code gets tested.
- **Consequences:** (+) coverage can only improve; (−) initial ratchets sit below the
  measured state to avoid blocking work.

## D14 — MCP HTTP Transport for docpipe's LLM (LangChain4j 1.21)

- **Context:** docpipe's LLM needed access to the prjxp MCP server's search tools
  (`vectorSearch`, `grep`, `readFile`, `readBySignature`) to query embedded project
  information during documentation generation. The existing LangChain4j MCP version
  (`1.13.0-beta23`) only supported `StdioMcpTransport` (subprocess), but the mcp-server
  runs as a Spring Boot web app on HTTP (`:7007/mcp`, streamable protocol).
- **Decision:** upgrade LangChain4j MCP to `1.21.0-beta31` (Oct 2026) which includes
  `StreamableHttpMcpTransport`; add HTTP transport branch to `McpClientManager.init()`;
  inject system prompt with `defaultProject` into `McPEnablingKIChatDecorator`; add
  `mcp-project` Handlebars resolver for explicit project context in prompt templates.
- **Consequences:** (+) docpipe's LLM can autonomously query the MCP server for project
  information; (−) requires mcp-server to be running and reachable at the configured URL;
  (−) LangChain4j beta version carries inherent instability risk (mitigated by comprehensive
  test coverage and the fact that MCP API is stable since `1.19.x`).

## D15 — LanguagePacks as the language extension unit (built-in beans + plugin JARs)

- **Context:** D5's SPI/annotation discovery works, but a *language* needs more than a
  chunker: a retriever, a MIME type, symbol metadata conventions and (for readers) a
  file-view provider. Scattering these across four extension points made "add a language"
  a multi-module change, and third parties could not add languages without forking.
- **Decision:** introduce `LanguagePack` (prjxp-common) as the single unit bundling one
  language's chunker side + retriever side + MIME. Built-in packs (Java) are
  Spring beans in the engine modules; **TypeScript, VB, C#, GDScript, COBOL, JCL, PL/I and
  prose Mathematics are external packs (plugin JARs)** in
  `./language-packs`, each loaded into its own isolating class loader
  (`LanguagePackPluginLoader`, registered pre-Bean via `ApplicationContextInitializer`
  from `spring.factories`). Delegation rule: **parent-first** for `de.spraener.prjxp.**`
  and `org.slf4j.**` (one host class identity), **child-first** for everything else
  (private plugin libraries stay isolated). Providers are no-arg factories
  (`LanguagePackProvider` SPI); every pack is validated at load time (contract +
  identity check) and a broken plugin is rejected without blocking the others. The
  `LanguagePackRegistry` is the single resolved view (plugin wins over built-in on
  language conflict) consumed by chunking (`LanguagePackBroker`), retrieval
  (`RetrieverRegistry`) and the grep language filter alike. Every pack also advertises
  its chunkable extensions (`LanguagePack#fileExtensions()`, default empty for binary
  compatibility), and the registry unions them into `defaultChunoWhiteList()` — the
  value a newly created or imported project starts with, so "supported by a pack" and
  "chunked by default" no longer drift apart. Plugins are mounted at
  runtime in Docker, never baked into the image; no hot reload (restart picks up
  changes); the host closes the class loaders on shutdown.
- **Consequences:** (+) "add a language" = one pack, or one JAR drop for third parties —
  zero core changes, zero host rebuild; (+) version-isolated private dependencies
  (two plugins may bundle different ANTLR versions); (+) host API identity is stable
  even if a plugin accidentally bundles API copies (rejected at load with a clear
  diagnostic); (−) one more class loader per plugin (accepted: few plugins, closed on
  shutdown); (−) no hot reload (accepted: restart is cheap in Docker).

## D16 — Code graph as an optional language-pack capability, keyed by chunk id

- **Context:** architecture-level questions ("what is X wired to?", "who implements Y?")
  cannot be answered by vector or grep search alone — they need typed relationships.
  Building them per language in the host would duplicate parsers and couple the core to
  every language; building them outside the pipeline would need a second file walk and a
  second parser invocation.
- **Decision:** the code graph is an **optional `LanguagePack` capability**
  (`codeGraph()`). The host (`CodeGraphCoordinator` in chunk-norris) drives every pack
  builder through the *same* walk as chunking (`beginRun`/`process`/`build`), weights each
  language's raw graph, dedupes nodes by id and merges them; only cluster ids get a
  language prefix in multi-language projects. **Graph node ids are byte-identical to the
  chunk ids**, so the host can stamp `graph_node` and the Leiden rating directly onto
  chunks, and the tools can move from a chunk to its neighbourhood without a mapping
  table. Builders are **precision-first**: only unambiguous, project-internal targets
  produce edges. The merged graph is persisted next to the JSONL
  (`*.graph.json`, `*.ast-neighbours.json`) and read lazily by `ProjectGraphStore`.
- **Consequences:** (+) no second walk, no host-side language code, no id mapping;
  (+) plugins can add graph support without touching the host (proven by `lp-csharp`,
  which added C# after the fact); (+) a broken builder only loses its own edges;
  (−) each pack owns the burden of keeping chunk ids and node ids identical (mitigated by
  a shared id helper per pack, e.g. `CSharpMemberIds`); (−) graph quality is
  language-dependent and uneven (parse recovery, dynamic typing); (−) the `graph*` tools
  are only meaningful for languages that ship a builder — today Java, C#, GDScript,
   Visual Basic, TypeScript, COBOL, JCL and PL/I; prose languages without a builder
   (Markdown, Mathematics) get no `graph*` support — their packs ship no `codeGraph()`.
   *(Superseded for TypeScript by D17.)*

## D17 — TypeScript code graph: hand-written line scanner, shared model, no IMPORT edges

- **Context:** TypeScript has no ANTLR grammar or tree-sitter parser available in the
  plugin's dependency set; the chunker already uses a pure regex/line-based scanner
  (`TypeScriptStructureScanner`). Reusing that scanner for the graph avoids a second
  parsing strategy and keeps node ids byte-identical to chunk ids.
- **Decision:** the `lp-typescript` pack ships a `TypeScriptCodeGraphBuilder` that
  consumes the shared `TypeScriptStructureScanner` model. The scanner is hardened
  (Phase 06) for `export default`, BOM, multi-line type headers, full member/field
  modifier syntax, constructor param-properties, rest/destructured params, and
  robustness against empty/unbalanced/cyclic files. The graph emits type/member/function
  nodes plus `CONTAINS`/`EXTENDS`/`IMPLEMENTS`/`FIELD`/`PARAM`/`RETURN`/`GENERIC_ARG`/
  `CALL` edges. There is deliberately **no** `IMPORT` edge (imports are parsed for
  type/call resolution but not emitted) and no `tsconfig` path-alias mapping.
  Weighting (Leiden) and `leiden_*` stamping is the host's job, as for all languages.
- **Consequences:** (+) no second parser, no host changes, ids stay byte-identical;
  (+) precision-first edge resolution (ambiguous/unresolvable → no edge);
  (−) regex/line-based parsing has inherent limits (single-line bodies, `static`
  methods, template-literal braces) — documented in the pack's README.


## D18 — Embedding model is a project property, guarded by an index meta file

- **Context:** all projects share one Lucene index, and documents and queries must live in the
  same vector space. A single global model forces every corpus onto one model (bad for a
  multilingual prose corpus next to English code) while a *silent* model switch makes queries
  incomparable to the stored vectors — the search still returns hits, just meaningless ones.
- **Decision:** `prjxp.embedding.*` is only the global **default**. A project declares its own
  profile with flat keys in `prjxp.yaml` (`embeddingModel`, `embeddingType`,
  `embeddingApiBaseURL`, `embeddingApiKey`, `embeddingDimension`, `embeddingTimeout`,
  `embeddingQueryPrompt`); `null` inherits, `""` for the query prompt means "explicitly no
  prefix". A single `ProjectEmbeddingModelResolver` merges profile and global and is used by both
  the ingest path and the query path. Every ingested chunk is stamped with
  `pxchunk_metadata.embedding_model`, and a successful full build/import writes
  `index-meta-<project>.json` (model, dimension, chunk count) next to the index.
- **Drift guard:** when the configured model differs from the indexed one, the hub refuses to
  search that project (`EmbeddingMismatchException`) and demands a full reindex. A missing meta
  (legacy index) only warns, so the upgrade does not lock existing projects. Live updates never
  write the meta — they re-embed only changed files and cannot vouch for the rest of the index.
- **Consequences:** (+) one project can use a specialised model without touching the others;
  (+) a wrong/mixed vector space becomes a loud error instead of silent noise; (+) the model
  travels with the data, so a restored index is still interpretable; (−) a model change is an
  expensive operation (full reindex); (−) all models must share the index dimension; (−) search
  thresholds are still global and tuned permissively while models are mixed (per-model
  thresholds are deferred).

## D19 — Reindex progress is reported per phase, including the enrichment phase

- **Context:** the enrichment (semantic graph + signatures) runs after the index swap and takes
  as long as embedding on large corpora (measured: ~7.7 min vs ~8.0 min on a 28k-chunk project,
  92 % of it kNN search). With a single 0–100 scale it stayed invisible at "100 %".
- **Decision:** a dedicated `ReindexStatus.ENRICHING` is set between `IMPORTING` and
  `COMPLETE` and the progress bar **restarts at 0 %** for that phase. The kNN search reports
  `(done, total)` through a `ProgressListener` (0–95 %), the signature build 95–100 %; writes
  to the registry are throttled to >=1 % or >=250 ms. Live updates never enter `ENRICHING`.
- **Consequences:** (+) an operator sees that the run is still working and how far along it is;
  (+) no data-format change; (−) the bar jumps back to 0 %, which is why the UI shows a phase
  label next to it.

## D20 — Semantic graph excludes boilerplate chunks

- **Context:** the semantic graph clusters chunks by kNN neighbourhood. On documentation
  corpora the repeated page preamble dominates: every Godot `class_*.rst` carries the same RST
  substitution block (`.. |virtual| replace:: …`), so the largest clusters contained an audio
  effect, a multiplayer spawner and an OpenXR class — boilerplate, not topic. Measured on
  `godot-docs`: 28,340 nodes / 8,021 stored clusters, cluster `s0` with 21 members sharing
  nothing but that preamble.
- **Decision:** a chunk is excluded from the graph (no edges, no cluster, no neighbours) when
  its whitespace-normalized text is identical in at least
  `prjxp.semanticGraph.boilerplateMinFiles` distinct files (default 3; 0 disables). Detection
  is a SHA-256 over the normalized text plus a distinct-*file* count — an identity rule, not a
  similarity threshold (the existing `threshold: 0.85` is exactly what let the preambles
  cluster). Graph metadata of suppressed chunks is cleared on write-back so no stale
  `leiden_weight` survives; the sidecar records `boilerplateMinFiles` and
  `boilerplateExcluded`.
- **Consequences:** (+) the largest clusters are topical again; measured 187 chunks in 4 text
  groups disappeared and `s0` became a coherent physics-query cluster; (+) structural and
  language-agnostic, no project-specific code; (+) the run log and sidecar make the effect
  auditable; (−) whole-chunk equality only — a shared paragraph *inside* otherwise unique
  chunks is not removed (line-level filtering is a possible follow-up); (−) cluster counts are
  not a stable success metric, because removing nodes re-partitions the graph.

## D21 — DocPipe in the hub is opt-in and model-gated

- **Context:** the hub runs DocPipe after a finished root pipeline for every project with a
  `.dp/` directory. On an imported third-party project whose `.dp` files reference stereotypes
  the operator never configured (and whose `providerUrl` still contained `${LM_STUDIO_URL}`),
  every document failed individually; the project was then stuck in the `DOCPIPE` phase and
  never reached `READY`, even though the code index was complete and searchable.
- **Decision:** the hub treats documentation generation as an **optional** stage. Before it
  starts, `DocPipePipelineListener` resolves every stereotype of every job through
  `KIChatProvider.unavailabilityReason(...)`. If any model is missing or any placeholder is
  unresolved, the stage is skipped with a single warning that names the stereotypes and the
  reason; no `DOCPIPE` status is written, and the normal terminal status applies. `KIChatProvider`
  itself fails fast on unresolved placeholders so the message is actionable instead of a
  `URISyntaxException` deep inside an HTTP client. A run that does start stays non-fatal:
  partial failures are summarised, the manifest is always written and whatever was generated is
  embedded.
- **Consequences:** (+) a project without a documentation model still becomes `READY` and
  searchable; (+) one clear message instead of N per-document stack traces; (+) the same
  preflight protects the DocPipe CLI path (`unavailabilityReason` is public API); (−) a
  misconfigured project silently gets no generated documentation — the warning in the hub log
  is the only signal (a project-level warning surface in the UI is deferred).

## D22 — Semantic-graph node selection is a LanguagePack decision, opt-in by default

- **Context:** `SemanticEdgeBuilder` in tibed previously hard-coded which chunks are
  semantic-graph nodes: a MIME whitelist plus section checks for Java and TypeScript
  (`classFrame`). Adding COBOL, JCL or PL/I would have required editing tibed — the
  storage/enrichment engine — for every new language, duplicating language knowledge in the
  host. Also, Java is split across two packs with the same MIME (chunker half + retriever
  half), so "look up the one pack for a MIME" would have been order-dependent.
- **Decision:** `LanguagePack#isSemanticGraphNode(String mimeType, Map<String,String>
  metadata)` answers the per-chunk question; its default is `false` (a pack and every older
  plugin compiled against the previous API contributes no node). `LanguagePackRegistry`
  indexes packs by MIME and exposes `packsForMime(mime)` as a **list**; the builder asks
  every matching pack and combines the answers with `anyMatch`. Only when no pack claims a
  MIME does the host fall back to `SourceMimes.DOC_MIMES` (markdown, PDF, plain text —
  chunked without a pack). Each code pack selects its frame level (Java/TS `classFrame`,
  COBOL `program`, JCL `job`, PL/I `procedure`); member chunks stay retrieval targets.
  Metadata keys arrive as raw Lucene field names (`pxchunk_metadata.<key>`), produced via
  `PxChunk.metadataFieldKey(...)`. kNN window, threshold, `k`, `requireMutual` and gamma
  remain host configuration (`prjxp.semanticGraph.*`), never pack settings.
- **Consequences:** (+) tibed holds no language knowledge; a new code pack opts into the
  semantic graph by overriding one method; (+) older plugin JARs keep loading and simply
  contribute no nodes (safe default); (+) one shared `SourceMimes` set removes duplicated
  MIME literals; (−) a new pack that forgets the override is silently absent from the
  semantic graph — documented as the default trap in the plug-in guide and pinned by
  golden tests per pack.

## D23 — Path globs (`excludePaths`/`sourcePaths`) instead of widening `sourceDirNames`

- **Context:** generated sources under `target/generated-sources/...` (`Foo.java`) were never
  indexed. The positional scan vetoes at the first excluded segment, i.e. at `target`, so
  `generated-sources` is never reached; a slash entry in `sourceDirNames` matches no single
  segment, and adding `target` to `sourceDirNames` would mark the entire build directory as
  sacred (including `target/classes`, stale artifacts) — it also defeats
  `StandardVetos.isBuildArtifact`, because both vetoes read the same `sourceDirNames`.
- **Decision:** file selection keeps two kinds of rules. Directory *names*
  (`excludeDirNames`/`sourceDirNames`) stay a cheap, case-insensitive segment scan. Precise
  subtrees are expressed as **project-relative globs** instead: `excludePaths` as a veto of its
  own, `sourcePaths` as an early lift inside both name-based vetoes
  (`DirectoryVetos.isExcludedDir` and `StandardVetos.isBuildArtifact`). `sourcePaths` only
  disables those two rules — size/hidden/image/whitelist vetos still apply — and `excludePaths`
  wins because the vetoes are OR-ed. Matching follows the platform file system (case-insensitive
  on Windows, case-sensitive on Linux/macOS) via `PathGlobs`, so the rule mirrors what the OS
  itself would consider the same path.
- **Consequences:** (+) `target/generated-sources/**` is indexable while the rest of `target`
  stays a build artifact; (+) no order-dependent config semantics — a veto is still a pure
  predicate; (+) the shared guard lives in both name-based vetoes, so the hard-coded
  `target`/`build` set needed no weakening; (−) one more config field per direction, which must
  also be round-tripped by the yaml parser/writer (flat keys in the `prjxp.yaml` marker file);
  (−) globs are anchored at the project root, so a multi-module project writes
  `**/target/generated-sources/**`.
