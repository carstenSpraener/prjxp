# lp-pl1 — PL/I Language Pack

Language pack plugin for **PL/I** (`.pli`, `.pl1`) for the prjxp retrieval
stack.

## Language identity

- **Language:** `pli`
- **MIME type:** `text/x-pl1-code`
- **Extensions** (case-insensitive): `.pli`, `.pl1`

## Capabilities

| Capability | Provided |
|---|---|
| Chunker | yes |
| Code graph | yes |
| Retriever | yes |
| File view | yes |
| Skeletonizer | yes |

## Chunk sections

Metadata key `pl1_code_section`. Frames contain only the lines outside their
members; members own their exact line ranges. Together they tile the file
without duplication; `rawFile` is the fallback for a file without a
recognisable procedure structure.

| section | chunk id | parent | content |
|---|---|---|---|
| `header` | `FILEBASE.PROLOGUE` | – | compiler directives and prologue comments above the first procedure |
| `procedure` | `MAIN` | – | the main procedure: signature, `DCL` block, statements outside nested procedures and labels |
| `procedure` | `MAIN.NESTED` | `MAIN` | a nested procedure (signature … `END name;` minus its own nested procedures and labels) |
| `label` | `MAIN.LABEL` | `MAIN` | a labelled statement group |

`graph_node` is stamped on top-level `procedure` (type node) and nested
`procedure` (method node, id `OUTER.INNER`) only; `header` and `label` chunks
carry no `graph_node`.

## Graph model

- **Nodes:** `MAIN` (type node) for a top-level procedure and `MAIN.NESTED`
  (method node) for a nested procedure — all with language `pli`. Labels are
  not nodes.
- **Edges:** `CONTAINS` (outer → nested procedure), `CALL` (procedure →
  procedure for `CALL name;`), `IMPORT` (`%INCLUDE` / `EXEC SQL INCLUDE`).
- **Resolution (static, precision-first):** a `CALL` to a name with exactly
  one candidate resolves internally; a name with several candidates (a
  duplicate simple name) yields **no** edge — picking one of several would be a
  guess; an unknown name is emitted as an external `CALL` (the host may resolve
  it to a COBOL program or another module). An include is internal when its
  member matches a known file base, external otherwise.

## Build & test

This is a **standalone Gradle project** — it is *not* part of the prjxp root
build. It consumes the host API `de.spraener.prjxp:prjxp-common` from the
**local Maven repository** (`mavenLocal`). Before building, publish it from the
prjxp root:

```bash
# from the prjxp root
./gradlew :prjxp-common:publishToMavenLocal
```

Then, from this directory:

```bash
./gradlew build       # compiles, runs the tests, enforces JaCoCo coverage
./gradlew shadowJar   # produces build/libs/lp-pl1-plugin.jar
```

From the prjxp root the same build is driven by `./gradlew buildLpPl1Plugin`
(aggregate: `./gradlew buildLegacyPacks`).

## Install

Copy the JAR into the host's `./language-packs/` directory:

```bash
cp lp-pl1/build/libs/lp-pl1-plugin.jar ./language-packs/
```

The pack is loaded at host startup — there is no hot reload, so a changed JAR
requires a restart. Override the directory with `PRJXP_LANGUAGE_PACKS_DIR`.

## Corpora

The test fixtures are hand-written in the style of the open-source **CardDemo**
(https://github.com/aws-samples/aws-mainframe-modernization-carddemo, Apache-2.0)
and **Bank-of-Z** (https://github.com/IBM/bank-of-z, Apache-2.0) corpora; no
snippet longer than 20 lines is embedded. No TAC/KICKS source is included.

## Golden rules

- **Never bundle `de.spraener.prjxp.**` or `org.slf4j.**` into the plugin JAR.**
  The host provides the API and logging with parent-first class delegation; a
  bundled copy would break class identity and the plugin is rejected at load.
  `prjxp-common` is therefore a `compileOnly` dependency, and `shadowJar`
  excludes `de/spraener/prjxp/common/**` and `org/slf4j/**`.
- The deliverable is `build/libs/lp-pl1-plugin.jar` for `./language-packs`.
