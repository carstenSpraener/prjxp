# lp-visualbasic — Visual Basic Language Pack

Language pack plugin for **Visual Basic** (VB.NET `.vb` and VBA `.bas`/`.cls`/`.frm`)
for the prjxp retrieval stack.
Visual Basic is chunked line/regex-based (no ANTLR, no parser).

## Standalone project

This is a **standalone Gradle project** — it is *not* part of the prjxp root build.
It consumes the host API `de.spraener.prjxp:prjxp-common` from the **local Maven
repository** (`mavenLocal`). Before building, publish it from the prjxp root:

```bash
# from the prjxp root
./gradlew :prjxp-common:publishToMavenLocal
```

## Layout

```
lp-visualbasic/
├── build.gradle
├── settings.gradle
├── gradlew, gradlew.bat, gradle/wrapper/   # Gradle wrapper (copied from lp-gdscript)
└── src/
    ├── main/java/de/spraener/prjxp/lpvisualbasic/   # the language pack (Phase 02+)
    └── test/java/de/spraener/prjxp/lpvisualbasic/   # tests
```

## Build

```bash
cd lp-visualbasic
./gradlew build
```

The build produces `lp-visualbasic/build/libs/lp-visualbasic-plugin.jar`. Copy it into
the host's `./language-packs/` directory to install it:

```bash
cp lp-visualbasic/build/libs/lp-visualbasic-plugin.jar ./language-packs/
```

In the container the directory is mounted at `/app-source/language-packs` and the JAR is
loaded at startup — it is never baked into the image. Override the directory with
`PRJXP_LANGUAGE_PACKS_DIR`.

## Retrieval side (Phase 03)

The pack ships a 1:1 port of the host's Visual Basic retrieval stack
(`VisualBasicRetriever`, `VisualBasicPromptSession`, `VisualBasicRankingService`,
`VisualBasicChunkRanker`, `ChunkNode`, `ChunkRankingStrategy`) plus the
`VisualBasicFileViewProvider` for lossless `readFile` rendering.

A plugin cannot receive Spring-managed configuration, so the ranking service
instantiates `GraphRerankConfig` with its built-in defaults
(`floor=0.8, bGraph=5.0, cap=5.0, wBase=1.0`); the host's
`prjxp.graph.rerank.*` properties are not visible to the plugin.

The default strategy list is the VB ranker (base) plus the
`VisualBasicLeidenWeightRankingStrategy` (a *modulator*): it supports exactly the
chunks the host stamped with a `leiden_weight` and contributes the additive graph bonus
`wBase*base + min(bGraph*weight, cap)`. Chunks without a `leiden_weight` are not
supported by the modulator, so they keep exactly the old base rank.

> **Note:** reading the host's `prjxp.graph.rerank.*` properties from the plugin
> (e.g. `Double.parseDouble(System.getProperty("prjxp.graph.rerank.bgraph", "5.0"))`)
> would give parity with the host, but that is an untested configuration path and is
> deliberately **out of scope** for this phase.

## Code graph (Phase 05)

The pack exposes a `CodeGraphBuilder` (`VisualBasicCodeGraphBuilder`) via
`LanguagePack#codeGraph()`, so the host's `CodeGraphCoordinator` drives it: one node per
type and per member (ids byte-identical to the chunker), a `CONTAINS` edge per member, and
the resolved structural edges (`EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`).
`Partial Class` declarations spread over several files are merged into a single type node.

The chunker stamps `graph_node` on the `classFrame` and `method` chunks (the value equals
the chunk id and the graph node id); the `imports`/`header` and `methodDoc` chunks carry no
`graph_node`. The host then maps chunk → node, weights the graph with the shared Leiden
weighter, and stamps `leiden_cluster_id`/`leiden_weight` — **all weighting is done by the
host**, never by the plugin.

### CALL edges — the five resolution stages

`VisualBasicCallResolver` resolves each call site conservatively (an unresolvable or
ambiguous site yields *no* edge, never a guessed one; self-edges and
`Handles`/`AddHandler`/`AddressOf`/`RemoveHandler` are dropped):

1. `New T` → the type node (a constructor call).
2. `Me` / `MyClass` → the enclosing type.
3. `MyBase` → the direct supertype.
4. A receiver identifier or a `With` expression → the receiver's declared type (or the
   receiver read as a type name).
5. An unqualified name → the enclosing type and its supertypes first, else the unique
   project-wide member.

For every non-constructor stage the member name is looked up in the target type and its
supertype chain: exactly one match wins, otherwise no edge.

### Documented limits

- **Simple module ids:** node ids are `Module.Member` (or `Module` for a VBA module/form);
  there is no namespace qualification.
- **No `IMPORT` edges:** `Imports` statements are not turned into graph edges.
- **No cross-language resolution:** a reference to a type not declared in the project
  (framework, other language) is never resolved to a node.

## Dialect hardening (Phase 06)

The scanner is hardened for real-world VB.NET **and** VBA/VB6 sources: a UTF-8 BOM on
line 1 is stripped, CRLF files scan identically to their LF twins, and umlauts in
identifiers and strings are fine. Line continuations (`_`, also with a trailing comment)
are joined for signature parsing, `:` splits statements, and `_` inside an identifier
(`my_var`) is not a continuation. Generic types keep their bare name
(`Class Repository(Of T)` → `Repository`) and field types keep their full declared text
(`List(Of String)`, `New Customer`, `Customer()`, `Integer?`), so `As New Customer`
yields a `FIELD` edge to `Customer`. VBA specifics are covered too: `Attribute VB_Name`
drives the module name (file base name as fallback), `Implements` yields an `IMPLEMENTS`
edge, `Property Get/Let/Set` pairs resolve like their VB.NET twins, and `Option`/`DefInt`
header lines are not members.

## Golden rules

- **Never bundle `de.spraener.prjxp.**` or `org.slf4j.**` into the plugin JAR.**
  The host provides the API and logging with parent-first class delegation; a
  bundled copy would break class identity and the plugin is rejected at load.
  `prjxp-common` is therefore a `compileOnly` dependency, and `shadowJar`
  excludes `de/spraener/prjxp/common/**` and `org/slf4j/**`.
- The deliverable is `build/libs/lp-visualbasic-plugin.jar` for `./language-packs`.
