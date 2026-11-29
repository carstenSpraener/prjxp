# Phase 04: Contract-Cleanup, Doku & Verifikation

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Die Deprecated-Brücken entfernen (finaler, sauberer Builder-Vertrag), die
  Language-Pack-Graph-Capability dokumentieren und den vollständigen Build verifizieren.
* **Target Files to Create/Modify:**
    * Modify: `prjxp-common/src/main/java/de/spraener/prjxp/common/language/CodeGraphBuilder.java`
    * Modify: `prjxp-common/src/test/java/de/spraener/prjxp/common/language/LanguagePackPluginLoaderTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/ChunkProcessTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/AstNeighboursArtifactTest.java`
    * Modify: `doc/LanguagePack_Plugin_Guide.md`
    * Modify: `doc/arc42/12_glossary.md`
    * Modify: `doc/arc42/05_building_block_view.md`

**File Scope (READ-ONLY):** ausschließlich die sieben Dateien oben.

## 2. Inline Required Context (Contracts & Signatures)

```java
// CodeGraphBuilder (Stand nach Phase 03 — zu bereinigender Vertrag)
public interface CodeGraphBuilder {
    boolean matches(File f);
    @Deprecated default void beginRun() { }
    default void beginRun(Path projectRoot) { beginRun(); }
    void process(File f);
    CodeGraph build();
    @Deprecated default Optional<CodeGraph> weightedGraph() { return Optional.empty(); }
}
```

```java
// Fake-Builder in ChunkProcessTest / AstNeighboursArtifactTest (aktuell)
CodeGraphBuilder builder = new CodeGraphBuilder() {
    @Override public boolean matches(File f) { return false; }
    @Override public void beginRun() {}
    @Override public void process(File f) {}
    @Override public CodeGraph build() { return graph; }
    @Override public Optional<CodeGraph> weightedGraph() { return Optional.of(graph); }
};
```

```markdown
<!-- doc/LanguagePack_Plugin_Guide.md: bestehende Struktur -->
## Building a plugin
### Minimal example
## The shared host API
## Delegation rule
## Golden rules
## Conflict rule
## Deployment
## Lifecycle
```

```markdown
<!-- doc/arc42/12_glossary.md, bestehende Zeile -->
| **LanguagePack** | The unit that bundles everything prjxp needs for one language: a chunking side (`findPxChunkers`/`listPostWalkChunkers`), a retrieval side (`retriever`) and the MIME type. ... |

<!-- doc/arc42/05_building_block_view.md, bestehendes Mermaid-Label -->
LP["LanguagePack<br/>language() mimeType()<br/>findPxChunkers() listPostWalkChunkers()<br/>retriever() bind(PxChunkDaoProvider)"]
```

## 3. Implementation

**Schritt 1 — Finaler Vertrag:**

`CodeGraphBuilder` ersetzen durch:

```java
package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.CodeGraph;

import java.io.File;
import java.nio.file.Path;

/**
 * Builds a code knowledge graph from source files.
 *
 * <p>Lifecycle (host-driven): {@link #beginRun(Path)} once, {@link #process(File)} per
 * matching file during the pre-walk, {@link #build()} after the walk. The host weights
 * and merges the raw graphs of all language packs; a builder must not rate nodes itself.
 *
 * <p>Optional capability: a pack that cannot build a graph returns
 * {@link java.util.Optional#empty()} from {@link LanguagePack#codeGraph()}.
 */
public interface CodeGraphBuilder {

    boolean matches(File f);

    /** Starts a run; {@code projectRoot} is used for project-relative file paths. */
    void beginRun(Path projectRoot);

    void process(File f);

    CodeGraph build();
}
```

**Schritt 2 — Test-Fakes bereinigen:**

In `ChunkProcessTest` und `AstNeighboursArtifactTest` jeweils ersetzen:

```java
@Override public void beginRun(Path projectRoot) {}
@Override public void process(File f) {}
@Override public CodeGraph build() { return graph; }
```

(also: `beginRun()` → `beginRun(Path)`, `weightedGraph()`-Override löschen;
`import java.nio.file.Path;` ergänzen, falls nicht vorhanden.)

In `LanguagePackPluginLoaderTest` den Test `codeGraphBuilderDefaultsBridgeToDeprecatedBeginRun()`
komplett entfernen (er testet ausschließlich die entfallenden Brückenmethoden).

**Schritt 3 — Plugin-Guide erweitern:**

Nach dem Abschnitt `## The shared host API` (vor `## Delegation rule`) einfügen:

````markdown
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
````

**Schritt 4 — arc42 aktualisieren:**

1. `12_glossary.md`, LanguagePack-Zeile ersetzen durch:
   ```markdown
   | **LanguagePack** | The unit that bundles everything prjxp needs for one language: a chunking side (`findPxChunkers`/`listPostWalkChunkers`), a retrieval side (`retriever`), optional readers (`fileViewProvider`) and an optional code graph (`codeGraph`, driven by the host's `CodeGraphCoordinator`), plus the MIME type. Built-in packs are Spring beans; external packs come from plugin JARs. |
   ```
2. `05_building_block_view.md`, Mermaid-Label ersetzen durch:
   ```
   LP["LanguagePack<br/>language() mimeType()<br/>findPxChunkers() listPostWalkChunkers()<br/>retriever() fileViewProvider()<br/>codeGraph() ?<br/>bind(PxChunkDaoProvider)"]
   ```

**Schritt 5 — Verifikation:**

```bash
./gradlew :prjxp-common:test :chunk-norris:test
./gradlew build
```

- Beide Läufe grün; JaCoCo-Ratchet unverändert erfüllt (≥ 80 % LINE).
- `git diff --stat` prüfen: nur erwartete Dateien geändert, kein `lucene-index-cal/` committen.

## 4. Definition of Done

- `CodeGraphBuilder` hat exakt noch `matches`, `beginRun(Path)`, `process`, `build`.
- Keine `@Deprecated`-Brücken mehr; alle Test-Fakes kompilieren gegen den finalen Vertrag.
- Plugin-Guide und arc42 beschreiben die Graph-Capability und den Host-Lifecycle.
- `./gradlew build` grün.
- Branch `feature/code-graph-language-packs` enthält alle Phasen als saubere Commits.
