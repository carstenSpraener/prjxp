# Language Pack Plugin Guide

How to build, deploy and operate external Language Packs for prjxp.

A **Language Pack** bundles everything prjxp needs to support one programming
language: a chunking side (files → `PxChunk`s) and a retrieval side (a
`GoldenRetriever`). Built-in packs (Java) are Spring beans inside the
engine modules; **TypeScript, Visual Basic, C#, GDScript, Mathematics, COBOL, JCL
and PL/I are external packs (plugin JARs)** that are loaded at startup into the
shared `LanguagePackRegistry` and become visible to chunking, retrieval and the
grep language filter alike.

## The in-tree packs

| Pack | Language | Extensions | MIME type |
|---|---|---|---|
| `lp-cobol` | `cobol` | `.cbl`, `.cob`, `.cpy`, `.bms` | `text/x-cobol-code` |
| `lp-csharp` | `csharp` | `.cs` | `text/x-csharp-code` |
| `lp-gdscript` | `gdscript` | `.gd` | `text/x-gdscript-code` |
| `lp-jcl` | `jcl` | `.jcl`, `.prc`, `.proc` | `text/x-jcl-code` |
| `lp-mathematics` | `mathematics` | `.tex` | `text/x-mathematics` |
| `lp-pl1` | `pli` | `.pli`, `.pl1` | `text/x-pl1-code` |
| `lp-visualbasic` | `visualbasic` | `.vb`, `.bas`, `.cls`, `.frm` | `text/x-visual-basic-code` |
| `lp-typescript` | `typescript` | `.ts` | `text/x-typescript-code` |

The three host-legacy packs (`lp-cobol`, `lp-jcl`, `lp-pl1`) each provide the full
capability set: chunker, code graph, retriever, file view and skeletonizer. CICS BMS
mapsets (`.bms`) are part of `lp-cobol`, not a separate pack. `lp-mathematics` is a
prose pack (chunker only, `prose() = true`).

**Resolution limitation:** COBOL and JCL symbol resolution is static — a `CALL`/`XCTL`
target is resolved from a literal, a single-literal `MOVE` of the same identifier, or a
literal JCL `SET` in the same job/proc scope. Dynamic program dispatch produces no graph
edge (a missing edge is cheaper than a fabricated one).

## Building a plugin

A plugin is a plain JAR with three ingredients:

1. **A dependency on `prjxp-common`** (from the local Maven repository) — and
   *only* on `prjxp-common`. The plugin must not depend on chunk-norris,
   golden-retriever or any other prjxp module.
2. **A `LanguagePack` implementation** with your language's chunker(s) and
   retriever.
3. **An SPI service file** that registers a `LanguagePackProvider` factory:

   `META-INF/services/de.spraener.prjxp.common.language.LanguagePackProvider`
   containing the fully qualified provider class name, e.g.:

   ```
   com.example.csharp.CSharpPackProvider
   ```

   The provider is a no-arg factory:

   ```java
   public class CSharpPackProvider implements LanguagePackProvider {
       @Override
       public LanguagePack create() {
           return new CSharpPack();
       }
   }
   ```

   The provider pattern (instead of registering the pack itself) keeps the
   pack's construction inside the plugin class loader.

### Minimal example

```java
public class CSharpPack implements LanguagePack {
    @Override public String language() { return "csharp"; }
    @Override public String mimeType() { return "text/x-csharp-code"; }

    // Optional but recommended: advertise what this pack can chunk. The host
    // unions these extensions over all loaded packs and uses the result as the
    // default chunoWhiteList for new and GitHub-imported projects.
    @Override public Set<String> fileExtensions() { return Set.of("cs"); }

    @Override
    public Stream<PxChunker> findPxChunkers(File f) {
        return Stream.of(new CSharpCodeChunker()).filter(c -> c.matches(f));
    }

    @Override
    public Optional<GoldenRetriever> retriever() {
        return Optional.of(new CSharpRetriever());
    }

    // Optional: the host calls bind() once after loading (before first use)
    // to hand the retriever access to the embedding store. Without it the
    // retriever degrades to best-effort (parts/parents only from the chunks
    // handed in per request); with it, full part reassembly + parent-frame
    // enrichment work in the host retrieval path.
    @Override
    public void bind(PxChunkDaoProvider chunkDaoProvider) {
        this.retriever = new CSharpRetriever(chunkDaoProvider);
    }
}
```

The `lp-visualbasic` plugin is a complete example of a language plugin: it provides
a `VisualBasicCodeChunker`, a `VisualBasicRetriever`, a `VisualBasicFileViewProvider`,
a `VisualBasicSourceSkeletonizer` (used by docpipe's `source-skeleton` helper) and a
`codeGraph()` override backed by `VisualBasicCodeGraphBuilder`. The host drives the
builder's lifecycle — `beginRun(projectRoot)` once, `process(file)` per matching file,
then `build()` — and the builder returns the **raw** graph; all weighting and clustering
happens in the host, never in the builder.

The `lp-typescript` plugin is the reference for a **regex/line-based** language pack:
a `TypeScriptCodeChunker` (pure regex, no parser dependency), a `TypeScriptRetriever`,
a `TypeScriptFileViewProvider` and a `codeGraph()` override backed by
`TypeScriptCodeGraphBuilder` (the second regex/line-based graph reference beside
`lp-gdscript`). The host drives the builder's lifecycle as for all packs; all weighting
and clustering happens in the host.

### File extensions and the default whitelist

`LanguagePack#fileExtensions()` returns the extensions this pack can chunk, **without the
leading dot** (e.g. `Set.of("cs")`, or several for VB: `Set.of("vb", "bas", "cls", "frm")`).
Keep it in sync with the pack's chunker `matches(...)` predicates.

- The host unions the sets of all loaded packs (built-ins + plugins) in
  `LanguagePackRegistry.supportedFileExtensions()` and joins them in
  `defaultChunoWhiteList()`.
- A newly created or GitHub-imported project starts with that value (current in-tree packs:
  `bas,bms,cbl,cob,cpy,cs,frm,gd,java,jcl,pl1,pli,prc,proc,tex,ts,vb`). `java,ts` is only
  the fallback when no pack declares anything — e.g. an old plugin JAR built against an
  earlier `prjxp-common`.
- The default is a *suggestion*: a project may always narrow its `chunoWhiteList`.
- The method has a default implementation returning an empty set, so a plugin that does not
  implement it still loads and chunks; it simply contributes nothing to the default list.

## The shared host API

Everything a plugin may use comes from **`prjxp-common`** (plus the JDK):
`LanguagePack`, `LanguagePackProvider`, `PxChunker`, `PxChunk`,
`GoldenRetriever`, `ScoredChunk`, `SearchHit`, `SearchParams`, `PxChunkDao`,
`PxChunkDaoProvider`,
… These types are loaded from the **host** class loader (see delegation rule),
so `instanceof` checks, casts and method dispatch across the class loader
boundary are safe.

## Optional capabilities

A pack may additionally provide a **code graph** for its language:

```java
@Override
public Optional<CodeGraphBuilder> codeGraph() {
    return Optional.of(new CSharpCodeGraphBuilder());
}
```

The host drives the lifecycle — `beginRun(projectRoot)` once, `process(file)` for every
file the builder's `matches(file)` accepts, then `build()`. A builder returns the **raw**
graph; the host weights it per language and merges all language graphs into the project
graph. Cluster ids of multi-language projects are prefixed with the language
(`java:c0`, `csharp:c1`). If your language cannot build a graph, omit the override
(the default returns `Optional.empty()`).

### Code graph contract

The graph only becomes useful if the host can tie nodes to chunks:

1. **Graph node ids must be byte-identical to your chunk ids.** The host stamps
   `graph_node` from the graph onto matching chunks and derives `leiden_cluster_id` /
   `leiden_weight` from it. If the two id schemes drift, chunks are enriched with ids
   that do not exist in the graph.
2. **Stamp `graph_node` in your chunker** (`GraphMetadata.GRAPH_NODE`) for type frames
   and members. Only type-level chunks are ranked (`ChunkProcess.enrichWithLeiden`
   skips method nodes by design), so a type frame per type is mandatory.
3. **Build the raw graph, not a rated one.** Weighting, per-language normalization,
   multi-language merging and clustering happen in the host
   (`CodeGraphCoordinator`). Do not pre-sort or pre-filter nodes.
4. **Precision first.** An unresolved or ambiguous name must produce *no* edge. The
   host cannot tell a wrong edge from a right one, so a missing edge is cheaper than
   a fabricated one.
5. **Edges are language-neutral** (`CONTAINS`, `EXTENDS`, `IMPLEMENTS`, `FIELD`,
   `PARAM`, `RETURN`, `GENERIC_ARG`, `ANNOTATION`, `CALL`, `IMPORT`). Classify
   inheritance by the *resolved target* (interface → `IMPLEMENTS`, class → `EXTENDS`),
   not by position in the base list.
6. **Search capabilities are host-side.** `ChunkerSearchCapabilitiesProvider`
   implementations are Spring beans in the host, not plugin contributions — a plugin
   cannot extend `byIndex` filters today (see arc42 TD-11).

### Semantic graph participation

The host builds a **semantic graph** independently of the code graph: chunks become
nodes, embedding-neighbour similarities become edges (kNN, threshold, `requireMutual`),
and Leiden assigns `semantic_cluster_id`. The kNN/Leiden policy is host configuration;
a pack only answers one question:

```java
@Override
public boolean isSemanticGraphNode(String mimeType, Map<String, String> metadata) {
    return "text/x-cobol-code".equals(mimeType)
            && CobolCodeSection.PROGRAM.getName().equals(
                    metadata.get(PxChunk.metadataFieldKey(CobolCodeSection.METADATA_KEY)));
}
```

- **Default `false`.** A pack that does not override this method contributes **no**
  semantic-graph node. This is the default trap: a new code pack is invisible to the
  semantic graph until it opts in.
- **Granularity is the pack's decision.** Choose the *frame* level — a unit that deserves
  its own semantic profile (Java/TypeScript `classFrame`, COBOL `program`, JCL `job`,
  PL/I `procedure`). Members (methods, paragraphs, steps) stay retrieval targets, not
  semantic entities.
- **Metadata keys are Lucene field names**, e.g. `pxchunk_metadata.cobol_code_section`.
  Use `PxChunk.metadataFieldKey("...")` instead of hard-coding the prefix.
- **No knobs in the pack.** `threshold`, `k`, `gamma` and `requireMutual` are host
  configuration (`PrjXPConfig.SemanticGraphConfig`); a pack that knows them would
  duplicate policy.
- **Doc formats need no pack.** Markdown/PDF/plaintext are chunked without a
  `LanguagePack`; the host falls back to `SourceMimes.DOC_MIMES` when no pack claims the
  MIME.

> **Why code↔code edges are absent:** the semantic graph maps *documentation*. Edges are
> kept only between doc and code nodes (`SemanticEdgeBuilder` drops code↔code edges);
> code-to-code relations belong to the separate code graph. A corpus consisting solely of
> code therefore selects nodes but forms no clusters — by design, not as a threshold
> problem. Doc→code edges exist to navigate from documentation into the code.

## Delegation rule

Each plugin JAR gets its own isolating class loader with this delegation:

| Package | Delegation | Why |
|---|---|---|
| `de.spraener.prjxp.**` | **parent-first** (host) | the whole host API must keep one class identity |
| `org.slf4j.**` | **parent-first** (host) | plugin log output goes through the host logging |
| everything else | **child-first** (plugin) | private plugin libraries stay isolated |

## Golden rules

1. **Never bundle `de.spraener.prjxp.**` classes** into the plugin JAR. A
   bundled copy breaks class identity and the plugin is rejected at load time
   (the host logs an error naming the JAR).
2. **Never bundle `org.slf4j.**` classes** — same reason.
3. **Only `prjxp-common` types and JDK types may cross the boundary** (i.e.
   appear in your `LanguagePack`/`PxChunker`/`GoldenRetriever` signatures).
4. **Private libraries may be bundled** (e.g. your own ANTLR version). They
   are loaded child-first, so two plugins with *incompatible versions of the
   same private library* can coexist — each sees its own copy.
5. **One JAR per plugin.** Each JAR in the plugin directory is one plugin with
   its own class loader.

## Conflict rule

If a plugin provides a pack with the same `language()` value as a built-in
pack (e.g. `java`), **the plugin wins**: the built-in pack is replaced and the
host logs a clear warning naming both packs. If two plugins provide the same
language, the first one (deterministic JAR order) wins.

## Deployment

### Hub (mcp-server)

Place the plugin JARs in the plugin directory — default `./language-packs`
relative to the working directory, configurable via:

- property `prjxp.language-packs.dir`, or
- environment variable `PRJXP_LANGUAGE_PACKS_DIR` (relaxed binding).

### Batch (chunk-norris)

The same mechanism applies to the chunk-norris batch run: point
`prjxp.language-packs.dir` (or `PRJXP_LANGUAGE_PACKS_DIR`) at the plugin
directory, e.g.

```bash
PRJXP_LANGUAGE_PACKS_DIR=./language-packs java -jar chunk-norris-all.jar ...
```

so that the static Lucene index contains the plugin's chunks (e.g. C#) for
later retrieval.

### Docker

The runtime image declares `/app-source/language-packs` as a volume (the apps
run with `WORKDIR /app-source`, so the default `./language-packs` resolves
there). Mount your plugins at runtime — they are never baked into the image:

```bash
docker run -v ./language-packs:/app-source/language-packs ...
```

or override the location entirely:

```bash
docker run -e PRJXP_LANGUAGE_PACKS_DIR=/plugins -v ./language-packs:/plugins ...
```

### The in-tree packs ship their JARs

This repository commits the in-tree plugin JARs into `./language-packs`
(`lp-cobol-plugin.jar`, `lp-csharp-plugin.jar`, `lp-gdscript-plugin.jar`,
`lp-jcl-plugin.jar`, `lp-mathematics-plugin.jar`, `lp-pl1-plugin.jar`,
`lp-visualbasic-plugin.jar`, `lp-typescript-plugin.jar`), so a fresh clone gets all
in-tree languages without a separate build step. The JARs are build artefacts and must
be regenerated whenever a pack's sources change:

```bash
./gradlew buildLpCobolPlugin buildLpCsharpPlugin buildLpGdscriptPlugin buildLpJclPlugin buildLpMathematicsPlugin buildLpPl1Plugin buildLpVisualbasicPlugin buildLpTypescriptPlugin
cp lp-*/build/libs/lp-*-plugin.jar language-packs/
```

CI enforces this: the `build` job re-copies the freshly built JARs over the
committed ones and fails on any difference (`git diff --exit-code --
language-packs/`). The shadow JARs are reproducible, so the comparison is a
byte comparison. Ignore the leftover `*-SNAPSHOT.jar` files in that directory;
they are untracked.

## Lifecycle

- Plugins are loaded **once at startup** (before any Bean is created) and
  cached for the lifetime of the process. **There is no hot reload** — add,
  remove or change a plugin JAR and restart the application.
- On an orderly shutdown the host closes the plugin class loaders (releasing
  the JAR file handles).
- A broken plugin (unreadable JAR, missing SPI entry, contract violation,
  class identity break) is **rejected with an error log that names the JAR**
  and does not block the other plugins.
