# Phase 02: CodeGraphCoordinator (Host-Treiber)

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Neuen `CodeGraphCoordinator` in `chunk-norris` implementieren. Er treibt
  alle Pack-Builder generisch (ein Walk), gewichtet **pro Sprache** und mergt zu einem
  Projekt-Graphen. In dieser Phase wird er noch **nicht** von `ChunkProcess` verwendet.
* **Target Files to Create/Modify:**
    * Create: `chunk-norris/src/main/java/de/spraener/prjxp/chuno/code/CodeGraphCoordinator.java`
    * Create: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/code/CodeGraphCoordinatorTest.java`

**File Scope (READ-ONLY):** ausschließlich die zwei Dateien oben.

## 2. Inline Required Context (Contracts & Signatures)

```java
// prjxp-common: CodeGraphBuilder (Stand nach Phase 01)
public interface CodeGraphBuilder {
    boolean matches(File f);
    @Deprecated default void beginRun() { }
    default void beginRun(Path projectRoot) { beginRun(); }
    void process(File f);
    CodeGraph build();
    @Deprecated default Optional<CodeGraph> weightedGraph() { return Optional.empty(); }
}

// LanguagePack
String language();
String mimeType();
default Optional<CodeGraphBuilder> codeGraph() { return Optional.empty(); }

// LanguagePackRegistry
public List<LanguagePack> all();   // built-in + plugins; pro Sprache können mehrere Hälften enthalten sein

// GraphWeighter
public interface GraphWeighter { CodeGraph apply(CodeGraph graph); }
// Spring-Bean: @Component @Primary class LeidenWeighter implements GraphWeighter

// VetoRegistry
public boolean shouldVeto(Path path, ProjectDefinition pd);

// ProjectDefinition (Lombok @Data)
public String getRootDir();

// Modell
public record CodeGraph(List<GraphNode> nodes, List<GraphEdge> edges) {
    public static CodeGraph empty();
    public Map<String, GraphNode> nodeById();
}
public record GraphNode(String id, String file, String language, boolean isMethod,
                        String clusterId, double weight) {
    public static GraphNode type(String fqn, String file, String language);
    public static GraphNode method(String fqnSignature, String file, String language);
    public GraphNode withRating(String clusterId, double weight);
}
public record GraphEdge(String source, String target, EdgeType type, boolean external) { }
public enum EdgeType { IMPORT, EXTENDS, IMPLEMENTS, FIELD, PARAM, RETURN, CALL, CONTAINS, GENERIC_ARG, ANNOTATION }
```

```java
// Bestehende Konstruktion im Test (Mockito):
VetoRegistry vetos = Mockito.mock(VetoRegistry.class);
Mockito.when(vetos.shouldVeto(Mockito.any(Path.class), Mockito.any(ProjectDefinition.class))).thenReturn(false);
```

## 3. Implementation (TDD)

**Schritt 1 — Tests zuerst (rot) — `CodeGraphCoordinatorTest`:**

Test-Doubles:
```java
private static LanguagePack pack(String language, CodeGraphBuilder builder) {
    return new LanguagePack() {
        @Override public String language() { return language; }
        @Override public String mimeType() { return "text/x-" + language; }
        @Override public Optional<CodeGraphBuilder> codeGraph() { return Optional.of(builder); }
    };
}
```

Fälle:
1. `weightedGraph_beforeBeginRun_isEmpty()`.
2. `beginRun_passesRootAndProcessesMatchingFilesOnly()`: Builder implementiert
   `beginRun(Path)` (merkt sich Root) und `matches` nur `.java`; ein `.java`- und ein
   `.txt`-File im TempDir → nur `.java` wurde `process`ed, Root == TempDir.
3. `beginRun_skipsVetoedFiles()`: Mock liefert für eine Datei `true` → nicht verarbeitet.
4. `beginRun_singleGraph_keepsClusterIdUnprefixed()`: Weighter = Lambda
   `g -> new CodeGraph(g.nodes().stream().map(n -> n.withRating("c0", 0.5)).toList(), g.edges())`;
   ein Pack → Node-Cluster `"c0"`, weight `0.5`.
5. `beginRun_twoGraphs_prefixesClusterIds()`: Pack `java` + Pack `csharp`, beide Weighter-Ergebnis
   `c0` → Cluster `"java:c0"` und `"csharp:c0"`, beide Nodes im Ergebnis.
6. `beginRun_mergesNodesAndEdgesAndRecomputesExternal()`: Graph A hat Node `A` + Edge
   `A → X` (external=true); Graph B hat Node `X` → gemergte Edge `A → X` hat `external=false`;
   doppelte Edge wird nur einmal aufgenommen.
7. `beginRun_brokenBuilderDoesNotBreakOtherPacks()`: Builder A wirft in `process`/`build`,
   Builder B liefert Graph → kein Throw, Graph B ist im Ergebnis.
8. `beginRun_duplicateNodeId_logsAndKeepsFirst()`: beide Graphen liefern Node `Same` mit
   unterschiedlichem File → erster gewinnt.

**Schritt 2 — Implementierung:**

Neue Klasse (Package `de.spraener.prjxp.chuno.code`):

```java
@Component
@RequiredArgsConstructor
@Log
public class CodeGraphCoordinator {
    private final LanguagePackRegistry languagePackRegistry;
    private final VetoRegistry vetoRegistry;
    private final GraphWeighter graphWeighter;

    private Map<String, CodeGraphBuilder> buildersByLanguage = Map.of();
    private CodeGraph weighted = CodeGraph.empty();

    /** Startet den Graph-Lauf für das Projekt (Batch-Reindex). */
    public void beginRun(ProjectDefinition pd) { ... }

    public Optional<CodeGraph> weightedGraph() { ... }   // leer, wenn keine Nodes
    public Map<String, GraphNode> nodeById() { ... }     // leer vor beginRun
    public Optional<GraphNode> node(String id) { ... }
    public void clear() { buildersByLanguage = Map.of(); weighted = CodeGraph.empty(); }
}
```

`beginRun`-Algorithmus:
1. `clear();`
2. Builder sammeln: über `languagePackRegistry.all()`; pro Pack `pack.codeGraph()`
   in try/catch; `buildersByLanguage.putIfAbsent(pack.language().toLowerCase(Locale.ROOT), builder)`
   (Registry kann Chunker-/Retriever-Hälften derselben Sprache enthalten).
3. Root: `Path.of(pd.getRootDir() == null || pd.getRootDir().isBlank() ? "." : pd.getRootDir())
   .toAbsolutePath().normalize()`.
4. `builder.beginRun(root)` pro Builder in try/catch (Warnung statt Abbruch).
5. **Ein** Walk: `Files.walk(root)`, `Files::isRegularFile`,
   `!vetoRegistry.shouldVeto(path, pd)`, `.sorted()`, pro Datei an alle Builder mit
   `matches(file)` dispatchen (`process` je Builder in try/catch).
6. Finish: pro Builder `build()` (try/catch). Leere/nicht-triviale Graphen
   (`nodes().isEmpty()`) überspringen. **Pro Sprache** `graphWeighter.apply(raw)`.
7. Präfix: nur wenn `> 1` nicht-leerer Graph. Dann für jeden Node
   `n.withRating(language + ":" + n.clusterId(), n.weight())`; `clusterId == null` bleibt null.
8. Merge:
   - Nodes: `LinkedHashMap<String, GraphNode>` mit `putIfAbsent`; bei Konflikt
     `log.warning("Duplicate code-graph node id '{}' ...")`.
   - Edges: Key `source + "\u0000" + target + "\u0000" + type`; `external` **nach** dem
     Node-Merge neu berechnen: `!nodeById.containsKey(edge.target())`.
9. `this.weighted = new CodeGraph(List.copyOf(nodeById.values()), List.copyOf(edges));`

**Schritt 3 — Verifikation:** `./gradlew :chunk-norris:test --tests '*CodeGraphCoordinatorTest'` grün,
danach `./gradlew :chunk-norris:test`, Coverage ≥ 80 %.

## 4. Definition of Done

- Coordinator kompiliert und ist als Spring-Bean (`@Component`) verfügbar.
- Alle acht Testfälle grün; keine Änderung an `ChunkProcess`, `JavaCodeGraphBuilder` oder `JavaCodeChunker`.
- Einsprachige Graphen bleiben unpräfixiert; mehrsprachige Cluster-IDs sind sprachpräfixiert.
- `external` wird nach dem Merge korrekt neu berechnet.
