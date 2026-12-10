# lp-mathematics — Language Pack for Mathematical Texts

Language pack plugin for **mathematical prose**: LaTeX or Markdown lecture notes,
textbooks and proofs with intact notation.

The pack knows *structure*, not a subject. It chunks documents at their proof structure
(`Definition`, `Satz`, `Theorem`, `Lemma`, `Korollar`, `Beweis`) and never splits a
display-math block. Analysis is the proving ground, not the implementation.

**It is a prose pack** (`prose() == true`): no code graph, no retriever. That flag keeps
its MIME type on the documentation side of `sourceType=code|docs`.

## Standalone project

This is a **standalone Gradle project** — it is *not* part of the prjxp root build.
It consumes the host API `de.spraener.prjxp:prjxp-common` from the **local Maven
repository** (`mavenLocal`). Publish it from the prjxp root first:

```bash
./gradlew :prjxp-common:publishToMavenLocal
```

## Build

```bash
cd lp-mathematics
./gradlew build
```

The build produces `lp-mathematics/build/libs/lp-mathematics-plugin.jar`. Copy it into
the host's `./language-packs/` directory to install it:

```bash
cp lp-mathematics/build/libs/lp-mathematics-plugin.jar ./language-packs/
```

The host loads packs **at startup** — restart the hub afterwards.

## Matching

| Extension | Claimed |
|---|---|
| `.tex` | always |
| `.md` | only with `-Dprjxp.lp.mathematics.markdown=true` |

A pack that claims `.md` unseats the generic documentation chunker for *every* Markdown
project, so Markdown support is opt-in.

Note that the whitelist still runs before the pack: a project must list `tex` (and `md`)
in `chunoWhiteList`, or the files are vetoed before any chunker sees them.

## Configuration

| System property | Default | Meaning |
|---|---|---|
| `prjxp.lp.mathematics.chunksize` | `2000` | hard upper bound of one part (characters) |
| `prjxp.lp.mathematics.minchunksize` | `800` | minimum before a structural break is allowed |
| `prjxp.lp.mathematics.markdown` | `false` | claim `.md` files as well |

## Tests

```bash
./gradlew test          # unit tests
./gradlew jacocoTestReport
```

The LINE coverage gate is 80 % (`check` depends on it).
