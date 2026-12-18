# 11. Risks and Technical Debt

## 11.1 Risks (current, with mitigations)

| # | Risk | Likelihood / Impact | Mitigation in place | Residual action |
|---|---|---|---|---|
| R1 | **Hub pipeline serialization:** one FIFO worker (Lucene single-writer) — many simultaneous imports queue up. | Med / Med | FIFO with idempotent enqueue; re-imports supersede in-flight runs; startup self-heal skips finished projects. | Consider per-project indexes or async embedding fan-out if hub scale demands it. |
| R2 | **Embedding model lock-in:** vector dimension is fixed per index (1024). Switching models invalidates all data. | Med / High | Docs state this explicitly; `LUCENE_VECTOR_DIMENSION` is a first-class env var. | Provide a re-embed helper / dual-index migration path. |
| R3 | **Broad `/import` mounts** make the 5s marker scan slow (huge sibling trees, slow bind mounts). | Med / Med | `scan-exclude-dir-names`, `.prjxp-exclude` markers, `scan-max-depth=8`; docs recommend narrow mounts. | None (documented); monitor poll duration in logs. |
| R4 | **Stale Lucene write lock** after a crash can block index open. | Low / High | Zero-byte `write.lock` is deleted and retried once; non-zero locks fail loudly. | None (heuristic accepted). |
| R5 | **MCP client fragmentation:** different clients speak different protocol versions. | Med / Low | `McpCompatibilityFilter` rewrites legacy `2025-06-18` requests. | Track Spring AI MCP protocol evolution; remove the filter once clients converge. |
| R7 | **Generated documentation quality** (docpipe) depends on retrieval + LLM; wrong statements could be committed. | Med / Med | Output is clearly marked as generated (postscript); prompts instruct "say so if not in context". | Human review gate for committed docs. |

## 11.2 Technical Debt (known, tracked)

| # | Item | Evidence | Priority |
|---|---|---|---|
| TD-1 | **Low coverage ratchets** in `golden-retriever` (0.35) and `docpipe` (0.30) — the most heuristic-heavy modules are the least tested. | root `build.gradle` ratchets table | Medium — raise as tests land (ratchet only moves up). |
| TD-2 | **`readBySignature` coverage is language-dependent.** The service is language-agnostic (Java, C# via plugin, …), but only languages whose chunkers write `symbol_*` metadata support it — TS, VB and the legacy packs (COBOL, JCL, PL/I) still don't. | `SymbolReaderService` (language-agnostic section keys/doc suffixes); `SymbolMetadata` usage in Java + C# chunkers only | Medium (TS/VB/legacy symbol metadata). |
| TD-3 | **German strings in user-facing output** (e.g. `"[weitere %d Klassen wegen Groessenlimit nicht enthalten]"`, fallback messages, some prompts). | `JavaPromptSession.buildPrompt`, `GRPromptEnrichment` abort message, `GldRtrvrQuestioner` prompt | Low–Medium (i18n pass). |
| TD-4 | **`prjxp-launcher`** is included in `settings.gradle` but empty — a dangling placeholder. | `settings.gradle` line 20; empty directory | Low (fill or remove). |
| TD-5 | **oragel incubator** is not part of the default build — its drift from `gldrtrvr` APIs goes unnoticed. | `encubator/oragel`, absent from `settings.gradle` includes | Low (gate with a profile or CI job). |
| TD-6 | **Ad-hoc dependency versions** in a few module build files (`langchain4j-http-client-jdk:1.13.1`, Handlebars `4.5.1`) bypass the version catalog rule. | `prjxp-common/build.gradle`, `docpipe/build.gradle` | Low (move to catalog). |
| TD-7 | **Two MCP protocol configurations** coexist: `streamable` (mcp-server module yaml) vs `STATELESS/sse` (`application.yaml.docker` fallback baked into the image). | both files | Low–Medium (align before next release). |
| TD-8 | **`PxChunk.fromContentAndMap` NPE risk** on missing `pxchunk_id` (unconditional `.toString()`). | `PxChunk.java:92` | Low (guard like the other fields). |
| TD-9 | **`getModelName` in `PxChunkDaoProvider` returns the project name** (copy-paste smell; method name lies). | `PxChunkDaoProvider.java:47` | Low (rename/fix or delete if unused). |
| TD-10 | **`createMetaChunk` in `JavaCodeChunker` returns an empty list** — dead code path left from earlier design. | `JavaCodeChunker.java:237` | Low (remove or implement). |
| TD-11 | **Search capabilities exist only for Java.** `SearchCapabilitiesRegistry` collects host Spring beans; `ChunkerSearchCapabilitiesProvider` has a single implementation (`JavaSearchCapabilitiesProvider`), because language section enums like `CSharpCodeSection` live in the plugin and cannot be referenced from the host. Consequence: `byIndex` filters (`symbolType`, `methodName`, `containerFqn`) are Java-only. | `mcp-server/.../SearchCapabilitiesRegistry.java:20`, `JavaSearchCapabilitiesProvider.java`; `lp-csharp/.../CSharpCodeSection.java` | Medium — either move the section enums to `prjxp-common` and add host providers, or make the capability SPI plugin-loadable. |
| TD-12 | **Graph helpers still assume Java-shaped ids in places.** `FileGraphService.graphFile` picks the type id as "first id without `#`" (for C# no id contains `#`, so it relies on the chunker emitting the type frame first); `PointerRenderer.fqnOf` cuts at `#` only, so pointer hints for C# methods point at the method instead of the declaring type. | `FileGraphService.java` (type-id selection), `PointerRenderer.java:174` | Low–Medium (prefer `GraphNode.isMethod()==false`, strip `(…)` for dot ids). |
| TD-13 | **C# graph quality depends on parse recovery.** Unsupported syntax (`out` arguments, nested generics `>>`, nullable generic arguments, discards, target-typed `new()`) makes the ANTLR parser recover mid-class; the remaining members are then attached to the namespace instead of the class (≈1.5 % of members, dangling `CONTAINS` sources). | `CSharpCodeGraphBuilder` (namespace-level containers), reproduced on a real corpus | Medium |
| TD-14 | **Chunks whose unit has no graph node** (C# fields, properties, events, indexers) still carry `graph_node`, i.e. an id the graph does not know. Consumers that resolve `graph_node` unconditionally get nothing; Leiden enrichment skips them. | `CSharpCodeChunker` (member stamping) vs. builder node set | Low (either drop the stamp or create member nodes). |
| TD-15 | **A skipped DocPipe is only visible in the hub log.** When a project has `.dp/` configuration but no usable chat model for one of its stereotypes, the run is skipped with a `WARN`; the project status stays `READY` and neither `lastError` nor the UI surfaces "documentation was not generated". | `DocPipePipelineListener` preflight; `ProjectInfo` has no warning field | Low–Medium (project-level warning, e.g. a `lastError`-style advisory). |
| TD-16 | **Semantic-graph participation is opt-in with a silent failure mode.** A new code pack that forgets to override `isSemanticGraphNode(...)` loads and chunks normally but contributes no semantic-graph node (and a pure-code project then has no semantic clusters). Legacy COBOL/JCL symbol resolution is static (dynamic dispatch yields no edge). | `LanguagePack#isSemanticGraphNode` default `false`; legacy pack tests pin frame-level selection | Low (golden tests per pack + guide; revisit if a pack ships without a test). |

## 11.3 Watch List (not debt, but to monitor)

- **Mixed embedding models vs. one threshold ladder:** projects may use different embedding
  models (see D18), but `PRJXP_MCP_VECTOR_START_SCORE` / `PRJXP_MCP_VECTOR_MIN_SCORE` are still
  global. While models are mixed they must be tuned permissively (currently 0.70 / 0.55), which
  costs precision on the model that would tolerate a higher cut-off. Per-model thresholds and
  query prompts in the project profile are the deferred follow-up.
- **Vector search score semantics:** Lucene KNN scores are not calibrated cosine
  similarities; the defaults were tuned empirically per model — re-validate when the global
  embedding model changes.
- **`allow-bean-definition-overriding=true`** masks duplicate bean definitions across the
  wide `@ComponentScan("de.spraener.prjxp")` — keep an eye on startup logs for overrides.
- **JSONL contract evolution:** adding/renaming `PxChunk` fields affects old index data
  and transfer files; keep backward-compatible defaults.
- **`LanguagePack` API evolution:** default methods (`fileExtensions()`,
  `isSemanticGraphNode()`, `codeGraph()`, `prose()`) keep old plugin JARs loadable, and CI
  byte-compares the committed JARs in `./language-packs` against the plugin sources —
  the source of truth is the packed JAR directory, so rebuild before release.
- **Graph cluster quality:** the Leiden weighting is dominated by high-cardinality
  `PARAM` edges, so a large share of nodes end up as singleton clusters (observed: ~77 %
  singletons, max cluster size 49 on a 3 300-node C# corpus). The semantic graph keeps
  only doc↔code edges, so code-only projects intentionally have no semantic clusters. Clusters are therefore not
  an architecture map yet — use them as a local neighbourhood hint. Re-validate if the
  weighting or edge mix changes. Boilerplate suppression (D20) removes the worst
  documentation clusters (identical page preambles, measured: 187 chunks on `godot-docs`), but
  shared *paragraphs* inside otherwise unique chunks still pull unrelated pages together.
  Measure cluster composition, not cluster count: removing nodes re-partitions the graph.
