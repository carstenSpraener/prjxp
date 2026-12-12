# lp-jcl — JCL Language Pack

Language pack plugin for **JCL** (`.jcl`, `.prc`, `.proc`) for the prjxp
retrieval stack.

## Language identity

- **Language:** `jcl`
- **MIME type:** `text/x-jcl-code`
- **Extensions** (case-insensitive): `.jcl`, `.prc`, `.proc`

## Capabilities

| Capability | Provided |
|---|---|
| Chunker | yes |
| Code graph | yes |
| Retriever | yes |
| File view | yes |
| Skeletonizer | yes |

## Chunk sections

Metadata key `jcl_code_section`. Frames contain only the lines *outside* their
steps (the `JOB`/`PROC` card, `SET`/`JCLLIB`/`INCLUDE` lines and comments);
members own their exact line ranges (the `EXEC` line plus its `DD` lines and
inline `SYSIN` payload). Together they tile the file without duplication;
`rawFile` is the fallback for a file without a recognisable container. A file
contains a `JOB` or a `PROC`, not both.

| section | chunk id | parent | content |
|---|---|---|---|
| `job` | `JOBNAME` | – | `JOB` card, `SET`/`JCLLIB`/`INCLUDE` lines and comment lines outside steps |
| `step` | `JOBNAME.STEPNAME` | `JOBNAME` | one `EXEC` statement plus its `DD` lines and inline `SYSIN` payload |
| `proc` | `PROCNAME` | – | a `PROC`/`PEND` block's header and lines outside steps |
| `procStep` | `PROCNAME.STEPNAME` | `PROCNAME` | one step inside a proc |

`graph_node` is stamped on `job` and `proc` (type nodes) and on `step` and
`procStep` (method nodes).

## Graph model

- **Nodes:** `JOBNAME`/`PROCNAME` (type nodes) and `JOBNAME.STEPNAME` /
  `PROCNAME.STEPNAME` (method nodes) — all with language `jcl`.
- **Edges:** `CONTAINS` (job/proc → step) and `CALL` (step → `PGM=` target,
  step → `PROC=` target).
- **Resolution (static, precision-first):** symbolic `&VAR` values are resolved
  from a literal `SET VAR=X` in the same job/proc scope (repeated resolution up
  to 5 hops); an unresolved value produces **no** edge — never a guess. The
  `external` flag is computed against the known containers and the host
  recomputes it after merging languages.
- **Cross-language:** `EXEC PGM=X` uses the same node id `X` as
  `PROGRAM-ID. X.` in COBOL; the host merges the language graphs, so the edge
  becomes internal once the COBOL pack contributes node `X`.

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
./gradlew shadowJar   # produces build/libs/lp-jcl-plugin.jar
```

From the prjxp root the same build is driven by `./gradlew buildLpJclPlugin`
(aggregate: `./gradlew buildLegacyPacks`).

## Install

Copy the JAR into the host's `./language-packs/` directory:

```bash
cp lp-jcl/build/libs/lp-jcl-plugin.jar ./language-packs/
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
- The deliverable is `build/libs/lp-jcl-plugin.jar` for `./language-packs`.
