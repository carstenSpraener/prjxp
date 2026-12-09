# lp-typescript

Standalone language-pack plugin for **TypeScript** (`.ts`) files.

The pack contains the full TypeScript side of the ProjectExpert pipeline:

* `TypeScriptCodeChunker` — splits a TypeScript file into semantic `PxChunk`s
  (class frame, imports, methods, JSDoc) using pure regex parsing.
* `TypeScriptCodeSection` — the section classification enum
  (`unknown`, `imports`, `methodDoc`, `method`, `classFrame`, `dependenciesInfo`).
* `TypeScriptRetriever` — the `GoldenRetriever` that turns TS search hits into LLM
  context (pointers / full content, JSDoc splicing, dependency info).
* `TypeScriptFileViewProvider` — the `FileViewProvider` that splices the complete
  source of a file back together from its index units (for `readFile`).
* `TypeScriptCodeGraphBuilder` — the `CodeGraphBuilder` that builds the TS code
  knowledge graph (type/member/function nodes plus `CONTAINS`/`EXTENDS`/`IMPLEMENTS`/
  `FIELD`/`PARAM`/`RETURN`/`GENERIC_ARG`/`CALL` edges).
* `TypeScriptLeidenWeightRankingStrategy` — the ranking modulator that turns the host's
  `leiden_weight` into an additive graph bonus (see [Code graph](#code-graph)).
* `TypeScriptLanguagePack` — the `LanguagePack` wiring the five together
  (language `typescript`, MIME `text/x-typescript-code`).

Chunk ids, section metadata values and the MIME type (`text/x-typescript-code`)
are byte-identical to the former built-in host implementation, so existing indexes
stay compatible.

## Build

The module is a standalone Gradle build (not part of the root `settings.gradle`).
`prjxp-common` is resolved from the local Maven repository:

```bash
# from the repository root:
./gradlew :prjxp-common:publishToMavenLocal

# then:
cd lp-typescript && ./gradlew build
```

`build` runs the tests, the JaCoCo coverage verification (80 % line coverage for
`de.spraener.prjxp.lptypescript.*`) and the `shadowJar` task, which produces
`build/libs/lp-typescript-plugin.jar` (the host's `prjxp-common` classes and
`org.slf4j` are excluded; the host provides them at runtime).

Chunk size and overlap can be tuned via the system properties
`typescript.chunksize` (default 1300) and `typescript.chunkoverlap` (default 100).

## Deploy

The build produces `lp-typescript/build/libs/lp-typescript-plugin.jar`. Copy it into the
host's `./language-packs/` directory to install it:

```bash
cp lp-typescript/build/libs/lp-typescript-plugin.jar ./language-packs/
```

In the container the directory is mounted at `/app-source/language-packs` and the JAR is
loaded at startup — it is never baked into the image. Override the directory with
`PRJXP_LANGUAGE_PACKS_DIR`.

**Breaking:** since the built-in TypeScript pack was removed from the host,
`chunoWhiteList: ts` now requires this JAR to be present — without it, `.ts` files are
silently dropped.

## Chunk-id contract

For a file `foo.ts` the chunker emits (ids are basename-based, not rebased onto the
project path):

| Unit | id | section |
|---|---|---|
| class frame | `foo.ClassName` | `classFrame` |
| imports | `foo.imports` | `imports` |
| class method | `foo.ClassName.method` | `method` |
| method JSDoc | `foo.ClassName.method.jsdoc` | `methodDoc` |
| top-level function | `foo.functionName` | `method` |

## Code graph

The pack ships a `codeGraph()` builder (`TypeScriptCodeGraphBuilder`), so TS projects get
full `graph*` support. Node ids are the scanner's ids verbatim — byte-identical to the
chunker's chunk ids — which is what lets the host map chunk → node.

* **Nodes:** types (classes, interfaces, enums, type aliases), their methods, and
  top-level functions (plus a synthetic module node for files with top-level functions).
  `export default class Foo` is detected (Phase 06); anonymous `export default class { }`
  is not.
* **Edges:** `CONTAINS`, `EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`,
  `GENERIC_ARG` and `CALL`. There is deliberately **no** `IMPORT` edge (imports are parsed
  for type/call resolution but not emitted) and no `ANNOTATION` edge (decorators are almost
  always external).
* **`CALL` resolution** is precision-first, in five stages: (1) `foo()`/`this.foo()` in the
  own type + `extends` chain, (2) `super.foo()`, (3) `x.foo()` via the receiver's declared
  type, (4) `new T()` → the constructor member or the type node, (5) `T.foo()`/`ns.foo()`
  via the import index. An ambiguous or unresolvable site yields **no** edge — never a
  guessed one.
* **`graph_node` stamping:** every `classFrame` and `method` chunk carries `graph_node`
  equal to its own id; `imports` and `methodDoc` chunks carry none.
* **Weighting is the host's job:** the host (`CodeGraphCoordinator` + `LeidenWeighter`)
  computes the Leiden `clusterId`/`weight` and stamps `leiden_cluster_id`/`leiden_weight`
  onto the type chunks (method nodes are skipped). The plugin's
  `TypeScriptLeidenWeightRankingStrategy` then turns `leiden_weight` into an additive graph
  bonus on top of the base rank; chunks without a `leiden_weight` keep exactly the old rank.

### Known limitations (documented, not fixed)

1. **Ids are basename-based.** Two `utils.ts` in different folders collide — a pre-existing
   chunk-id issue, not new. The host warns on merge and keeps the first node.
2. **No import-alias mapping via `tsconfig`** — only relative paths are resolved.
3. **Brace counting does not see strings/template literals.** A `}` in a template literal can
   shorten a member boundary (frozen chunk behaviour). Consequence: fewer `CALL` edges, never
   wrong ones.
4. **Getters/setters and arrow-function properties are not chunked** and are therefore not
   method nodes (no `graph_node` target).
5. **`.d.ts` declarations** (`declare`) produce no nodes.
6. **No `IMPORT`/`ANNOTATION` edges** (see the edge matrix above).
7. **No cross-language resolution** (TS → Java/JS). Foreign-language targets are `external`.
8. **Single-line method bodies** (`foo() { return 42; }`) are not detected — the method
   pattern requires the signature line to end with `{`. Such methods get no chunk and no
   graph node.
9. **`static` methods** are not detected — the method pattern does not include `static`
   as a modifier. Such methods get no chunk and no graph node.

## Not included

* **No source skeletonizer** — there is no TS skeleton mode.
