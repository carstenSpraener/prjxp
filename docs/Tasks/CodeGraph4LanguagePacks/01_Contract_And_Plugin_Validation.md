# Phase 01: Contract & Plugin-Validation (Übergangs-Vertrag)

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Den Builder-Vertrag migrationsfähig machen (`beginRun(Path)` als neuer
  Einstieg, alte Methoden als Deprecated-Brücken) und `pack.codeGraph()` bei der
  Plugin-Validierung ausführen. Nach dieser Phase kompiliert `chunk-norris` unverändert.
* **Target Files to Create/Modify:**
    * Modify: `prjxp-common/src/main/java/de/spraener/prjxp/common/language/CodeGraphBuilder.java`
    * Modify: `prjxp-common/src/main/java/de/spraener/prjxp/common/language/LanguagePackPluginLoader.java`
    * Modify: `prjxp-common/src/testFixtures/resources/plugin-fixtures/good/src/de/spraener/prjxp/pluginfix/good/GoodPackProvider.java`
    * Create: `prjxp-common/src/testFixtures/resources/plugin-fixtures/graph-contract-violation/src/de/spraener/prjxp/pluginfix/graphviolation/GraphContractViolatingProvider.java`
    * Modify: `prjxp-common/src/test/java/de/spraener/prjxp/common/language/LanguagePackPluginLoaderTest.java`

**File Scope (READ-ONLY):** ausschließlich die fünf Dateien oben.

## 2. Inline Required Context (Contracts & Signatures)

```java
// IST-ZUSTAND CodeGraphBuilder.java (vollständig)
package de.spraener.prjxp.common.language;

import de.spraener.prjxp.common.model.CodeGraph;
import java.io.File;
import java.util.Optional;

public interface CodeGraphBuilder {
    boolean matches(File f);
    void beginRun();
    void process(File f);
    CodeGraph build();
    default Optional<CodeGraph> weightedGraph() { return Optional.empty(); }
}
```

```java
// LanguagePack.java — bestehende Capability (NICHT ändern, nur zur Referenz)
default Optional<CodeGraphBuilder> codeGraph() { return Optional.empty(); }
```

```java
// LanguagePackPluginLoader.instantiateAndValidate — bestehender Validierungsblock
try {
    pack.language();
    pack.mimeType();
    pack.retriever();
    pack.listPostWalkChunkers().toList();
    pack.fileViewProvider();
} catch (Throwable t) {
    log.error("Rejecting plugin {} ({}): contract validation failed ({})",
            jar.getName(), pack.getClass().getName(), t.toString());
    return null;
}
```

```java
// GoodPackProvider.java — bestehende Struktur (Klassenname GoodPack)
public static class GoodPack implements LanguagePack {
    @Override public String language() { return "goodlang"; }
    @Override public String mimeType() { return "text/x-goodlang-code"; }
    @Override public Stream<PxChunker> findPxChunkers(File f) { return Stream.of(new GoodChunker()); }
    @Override public Optional<GoldenRetriever> retriever() { return Optional.of(new GoodRetriever()); }
}
```

```java
// Test-Helfer in LanguagePackPluginLoaderTest
private static final List<String> GOOD_SOURCES =
        List.of("de/spraener/prjxp/pluginfix/good/GoodPackProvider.java");
private static final String GOOD_PROVIDER = "de.spraener.prjxp.pluginfix.good.GoodPackProvider";
// PluginJarBuilder.build(pluginDir, "<jarName>", List.of("<src-paths>"), "<provider-fqcn>");
// assertThat(logAppender.list).anyMatch(e -> e.getLevel() == Level.ERROR
//     && e.getFormattedMessage().contains("contract validation failed"));
```

## 3. Implementation (TDD)

**Schritt 1 — Tests zuerst (rot):**

1. In `LanguagePackPluginLoaderTest`:
   - Neuer Test `loadedPackExposesCodeGraphCapability()`:
     ```java
     @Test
     void loadedPackExposesCodeGraphCapability() throws IOException {
         PluginJarBuilder.build(pluginDir, "good", GOOD_SOURCES, GOOD_PROVIDER);
         LanguagePack pack = loader(pluginDir.toFile()).loadAll().get(0);
         assertThat(pack.codeGraph()).isPresent();
     }
     ```
   - Neuer Test `graphContractViolationIsDetectedAtLoadTime()`:
     ```java
     @Test
     void graphContractViolationIsDetectedAtLoadTime() throws IOException {
         PluginJarBuilder.build(pluginDir, "graph-contract-violation",
                 List.of("de/spraener/prjxp/pluginfix/graphviolation/GraphContractViolatingProvider.java"),
                 "de.spraener.prjxp.pluginfix.graphviolation.GraphContractViolatingProvider");
         List<LanguagePack> packs = loader(pluginDir.toFile()).loadAll();
         assertThat(packs).isEmpty();
         assertThat(logAppender.list).anyMatch(e -> e.getLevel() == Level.ERROR
                 && e.getFormattedMessage().contains("contract validation failed"));
     }
     ```

**Schritt 2 — Implementierung:**

1. `CodeGraphBuilder` ersetzen durch:
   ```java
   package de.spraener.prjxp.common.language;

   import de.spraener.prjxp.common.model.CodeGraph;

   import java.io.File;
   import java.nio.file.Path;
   import java.util.Optional;

   /** Builds a code knowledge graph from source files. ... (Javadoc: getrieben vom Host) */
   public interface CodeGraphBuilder {

       boolean matches(File f);

       /** @deprecated Übergangsbrücke; Implementierungen sollen {@link #beginRun(Path)} überschreiben. */
       @Deprecated
       default void beginRun() { }

       /** Startet einen Lauf; {@code projectRoot} dient zur Berechnung relativer Dateipfade. */
       default void beginRun(Path projectRoot) { beginRun(); }

       void process(File f);

       CodeGraph build();

       /** @deprecated Gewichtung wandert in den Host; wird in Phase 04 entfernt. */
       @Deprecated
       default Optional<CodeGraph> weightedGraph() { return Optional.empty(); }
   }
   ```

2. `LanguagePackPluginLoader`: im Validierungs-try-Block nach `pack.fileViewProvider();`
   die Zeile `pack.codeGraph();` ergänzen.

3. `GoodPackProvider`: Imports ergänzen und Capability implementieren:
   ```java
   import de.spraener.prjxp.common.language.CodeGraphBuilder;
   import de.spraener.prjxp.common.model.CodeGraph;
   import de.spraener.prjxp.common.model.GraphNode;
   import java.nio.file.Path;

   @Override
   public Optional<CodeGraphBuilder> codeGraph() {
       return Optional.of(new GoodGraphBuilder());
   }

   public static class GoodGraphBuilder implements CodeGraphBuilder {
       private Path root;
       @Override public boolean matches(File f) { return f.getName().endsWith(".good"); }
       @Override public void beginRun(Path projectRoot) { this.root = projectRoot; }
       @Override public void process(File f) {
           // no-op: der Fixture-Test prüft nur die Capability-Existenz
       }
       @Override public CodeGraph build() {
           return new CodeGraph(List.of(GraphNode.type("good.Node", "Good.good", "goodlang")), List.of());
       }
   }
   ```

4. Neue Fixture `GraphContractViolatingProvider.java` (vollständig):
   ```java
   package de.spraener.prjxp.pluginfix.graphviolation;

   import de.spraener.prjxp.common.language.CodeGraphBuilder;
   import de.spraener.prjxp.common.language.LanguagePack;
   import de.spraener.prjxp.common.language.LanguagePackProvider;

   import java.util.Optional;

   public class GraphContractViolatingProvider implements LanguagePackProvider {
       @Override public LanguagePack create() { return new GraphContractViolatingPack(); }

       public static class GraphContractViolatingPack implements LanguagePack {
           @Override public String language() { return "graphviolation"; }
           @Override public String mimeType() { return "text/x-graphviolation-code"; }
           @Override public Optional<CodeGraphBuilder> codeGraph() {
               throw new NoClassDefFoundError("simulated graph linkage error");
           }
       }
   }
   ```

**Schritt 3 — Verifikation:** `./gradlew :prjxp-common:test` grün, Coverage ≥ 80 %.

## 4. Definition of Done

- `./gradlew :prjxp-common:test` grün.
- Neue Plugin-Tests grün; `chunk-norris` kompiliert weiterhin ohne Änderung.
- `LanguagePackPluginLoader` ruft `pack.codeGraph()` in der Validierung auf.
- Keine Entfernung von `beginRun()`/`weightedGraph()` in dieser Phase (Phase 04).
