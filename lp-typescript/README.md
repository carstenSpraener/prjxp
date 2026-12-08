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
* `TypeScriptLanguagePack` — the `LanguagePack` wiring the four together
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

Drop the fat JAR into the host's language-pack directory — the host loads it into an
isolating class loader at startup (no host rebuild, no core changes):

```bash
cp lp-typescript/build/libs/lp-typescript-plugin.jar ./language-packs/
```

In Docker the JAR is mounted into `/app-source/language-packs` (see the root
`docker-compose.yml`). **Breaking:** since the built-in TypeScript pack was removed
from the host, `chunoWhiteList: ts` now requires this JAR to be present — without it,
`.ts` files are silently dropped.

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

## Not included

* **No code graph** — the pack ships no `codeGraph()` builder, so TS projects get no
  `graph*` support (see arc42 D16).
* **No source skeletonizer** — there is no TS skeleton mode.
