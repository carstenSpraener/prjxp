# lp-cobol — COBOL Language Pack

Language pack plugin for **COBOL** (`.cbl`, `.cob`, `.cpy`) and CICS BMS mapsets
(`.bms`) for the prjxp retrieval stack.

## Language identity

- **Language:** `cobol`
- **MIME type:** `text/x-cobol-code`
- **Extensions** (case-insensitive): `.cbl`, `.cob`, `.cpy`, `.bms`

## Capabilities

| Capability | Provided |
|---|---|
| Chunker | yes |
| Code graph | yes |
| Retriever | yes |
| File view | yes |
| Skeletonizer | yes |

## Chunk sections

Metadata key `cobol_code_section`. Frames contain only the lines outside their
members; members own their exact line ranges. Together they tile the file without
duplication; `rawFile` is the fallback for a `.cbl`/`.cob` file without a
recognisable `PROGRAM-ID`.

| section | chunk id | parent | content |
|---|---|---|---|
| `program` | `PROGRAM` | – | every line of the program outside paragraphs and `01` records |
| `paragraph` | `PROGRAM.PARAGRAPH` | `PROGRAM` | one paragraph or one `SECTION` |
| `record` | `PROGRAM.RECORD.NAME` | `PROGRAM` | one `01`-level group including its `05`/`10`/`15` levels and `REDEFINES` |
| `copybook` | `COPYBOOK` (file base) | – | copybook frame: lines outside `01` records |
| `copybookRecord` | `COPYBOOK.RECORD.NAME` | `COPYBOOK` | one `01`-level group in a copybook |
| `bmsMapset` | `MAPSET` | – | `DFHMSD` header/footer lines |
| `bmsMap` | `MAPSET.MAP` | `MAPSET` | one `DFHMDI` map including its `DFHMDF` fields |

`graph_node` is stamped only where the id equals a graph node id: `program`,
`copybook`, `bmsMapset` and `bmsMap` (type nodes) and `paragraph` (method node).
Records and copybook records are not graph nodes and get no `graph_node`.

## Graph model

- **Nodes:** `PROGRAM` (type), `PROGRAM.PARAGRAPH` (method), `COPYBOOK` (type),
  `MAPSET` (type), `MAPSET.MAP` (type) — all with language `cobol`.
- **Edges:** `CONTAINS` (program → paragraph, mapset → map; copybooks have no member
  nodes), `IMPORT` (program → copybook for `COPY`), `CALL` (program/paragraph →
  paragraph for `PERFORM`/`GO TO`; program → program for `CALL 'X'` and
  `EXEC CICS LINK|XCTL PROGRAM(...)`).
- **Resolution (static, precision-first):** a `PROGRAM(x)` target resolves from
  (a) a direct literal, or (b) an identifier whose *every* `MOVE` in the same program
  writes the same literal. Unresolved *static* names become external edges; dynamic
  names (ambiguous or non-literal) produce **no** edge — never a guess.
- **Cross-language:** `PROGRAM-ID. X.` uses the same node id `X` as `EXEC PGM=X` in
  JCL; the host merges the language graphs and marks the edge internal when the
  target exists.

## Build & test

This is a **standalone Gradle project** — it is *not* part of the prjxp root build.
It consumes the host API `de.spraener.prjxp:prjxp-common` from the **local Maven
repository** (`mavenLocal`). Before building, publish it from the prjxp root:

```bash
# from the prjxp root
./gradlew :prjxp-common:publishToMavenLocal
```

Then, from this directory:

```bash
./gradlew build       # compiles, runs the tests, enforces JaCoCo coverage
./gradlew shadowJar   # produces build/libs/lp-cobol-plugin.jar
```

From the prjxp root the same build is driven by `./gradlew buildLpCobolPlugin`
(aggregate: `./gradlew buildLegacyPacks`).

## Install

Copy the JAR into the host's `./language-packs/` directory:

```bash
cp lp-cobol/build/libs/lp-cobol-plugin.jar ./language-packs/
```

The pack is loaded at host startup — there is no hot reload, so a changed JAR
requires a restart. Override the directory with `PRJXP_LANGUAGE_PACKS_DIR`.

## Corpora

The test fixtures are hand-written in the style of the open-source **CardDemo**
(https://github.com/aws-samples/aws-mainframe-modernization-carddemo, Apache-2.0)
and **Bank-of-Z** (https://github.com/IBM/bank-of-z, Apache-2.0) corpora; no snippet
longer than 20 lines is embedded. No TAC/KICKS source is included.

## Golden rules

- **Never bundle `de.spraener.prjxp.**` or `org.slf4j.**` into the plugin JAR.**
  The host provides the API and logging with parent-first class delegation; a
  bundled copy would break class identity and the plugin is rejected at load.
  `prjxp-common` is therefore a `compileOnly` dependency, and `shadowJar`
  excludes `de/spraener/prjxp/common/**` and `org/slf4j/**`.
- The deliverable is `build/libs/lp-cobol-plugin.jar` for `./language-packs`.
