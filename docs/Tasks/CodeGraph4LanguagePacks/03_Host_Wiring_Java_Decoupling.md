# Phase 03: Host-Wiring & Java-Entkopplung

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Den `CodeGraphCoordinator` verdrahten. `JavaCodeGraphBuilder` wird ein reiner
  Builder (kein Event-Listener, kein eigener Walk, keine Gewichtung), `JavaCodeChunker` und
  `ChunkProcess` hängen nur noch am Coordinator, und die Leiden-Anreicherung wird generisch
  (für alle Sprachen).
* **Target Files to Create/Modify:**
    * Modify: `chunk-norris/src/main/java/de/spraener/prjxp/chuno/code/java/JavaCodeGraphBuilder.java`
    * Modify: `chunk-norris/src/main/java/de/spraener/prjxp/chuno/code/java/JavaCodeChunker.java`
    * Modify: `chunk-norris/src/main/java/de/spraener/prjxp/chuno/ChunkProcess.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/code/java/JavaCodeGraphBuilderTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/code/java/JavaCodeChunkerGraphMetadataTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/ChunkProcessTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/ChunkProcessExecuteForFilesTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/AstNeighboursArtifactTest.java`

**File Scope (READ-ONLY):** ausschließlich die acht Dateien oben.

## 2. Inline Required Context (Contracts & Signatures)

```java
// Neu aus Phase 02
@Component
@RequiredArgsConstructor
public class CodeGraphCoordinator {
    public CodeGraphCoordinator(LanguagePackRegistry r, VetoRegistry v, GraphWeighter w);
    public void beginRun(ProjectDefinition pd);
    public Optional<CodeGraph> weightedGraph();          // leer vor beginRun / ohne Nodes
    public Map<String, GraphNode> nodeById();
    public Optional<GraphNode> node(String id);
    public void clear();
}

// CodeGraphBuilder (nach Phase 01)
boolean matches(File f);
@Deprecated default void beginRun() { }
default void beginRun(Path projectRoot) { beginRun(); }
void process(File f);
CodeGraph build();
@Deprecated default Optional<CodeGraph> weightedGraph() { return Optional.empty(); }
```

```java
// IST JavaCodeGraphBuilder (relevante Stellen)
@Component @RequiredArgsConstructor @Log
public class JavaCodeGraphBuilder implements CodeGraphBuilder {
    private final JavaFQNamesMapper fqNamesMapper;
    private final GraphWeighter graphWeighter;
    private final VetoRegistry vetoRegistry;
    private final JavaParserFactory javaParserFactory;
    private Path rootDir;
    private CodeGraph weighted;

    public void setRootDir(Path rootDir) { ... }
    @Override public void beginRun() { /* clears ...; rootDir bleibt */ }
    @Override public Optional<CodeGraph> weightedGraph() { return Optional.ofNullable(weighted); }
    @Order(20) @EventListener(SpringPreWalkEvent.class)
    public void onPreWalk(SpringPreWalkEvent<PrjXPConfig> event) {
        beginRun();
        this.rootDir = Path.of(event.project().getRootDir()).toAbsolutePath().normalize();
        Files.walk(rootDir)...forEach(p -> process(p.toFile()));
        CodeGraph graph = build();
        this.weighted = graphWeighter.apply(graph);
    }
    @Override public CodeGraph build() { /* unverändert */ }
}
// `vetoRegistry`/`graphWeighter` werden NUR in onPreWalk/beginRun/weightedGraph benutzt.
```

```java
// IST JavaCodeChunker (relevante Stellen)
private final JavaCodeGraphBuilder javaCodeGraphBuilder;
private Map<String, GraphNode> graphNodes() {
    return javaCodeGraphBuilder.weightedGraph().map(CodeGraph::nodeById).orElse(Map.of());
}
private void applyGraphMetadata(PxChunk c, String graphNode, Map<String, GraphNode> graphNodes) {
    if (graphNode == null || graphNode.isBlank()) return;
    GraphNode node = graphNodes.get(graphNode);
    if (node == null) return;
    c.getMetadata().put(GraphMetadata.GRAPH_NODE, graphNode);
    if (node.clusterId() != null) c.getMetadata().put(GraphMetadata.LEIDEN_CLUSTER_ID, node.clusterId());
    c.getMetadata().put(GraphMetadata.LEIDEN_WEIGHT, String.valueOf(node.weight()));
}
```

```java
// IST ChunkProcess (relevante Stellen)
private final LanguagePackRegistry languagePackRegistry;

public void executeForProject(ProjectDefinition pd) throws Exception {
    ...
    eventPublisher.publishEvent(new SpringPreWalkEvent<>(cfg, pd));
    Files.walk(...).forEach(path -> handlePath(out, pd, path));
    doPostWalk(out);
    writeGraphArtifact(pd, session);
    writeAstNeighboursArtifact(pd, session);
    ...
}

protected void handlePath(PrintStream out, ProjectDefinition pd, Path p) {
    factory.createChunker(p.toFile())...flatMap(c -> c.chunk(p.toFile()))
        .map(chunk -> { rebase...; nodeToChunkId.put(graphNode, chunk.getId()); return chunk; })
        .map(this::toJSONL).forEach(out::println);
}

private CodeGraph weightedGraph() {
    if (languagePackRegistry == null) return null;
    for (LanguagePack pack : languagePackRegistry.all()) {
        Optional<CodeGraphBuilder> builder = pack.codeGraph();
        if (builder != null && builder.isPresent()) {
            Optional<CodeGraph> graph = builder.get().weightedGraph();
            if (graph != null && graph.isPresent()) return graph.get();
        }
    }
    return null;
}
private Map<String, GraphNode> weightedGraphNodes() { ... weightedGraph().nodeById() ... }
private void enrichWithLeiden(PxChunk chunk, Map<String, GraphNode> graphNodes) {
    if (chunk == null || chunk.getParent() == null || graphNodes.isEmpty()) return;
    GraphNode node = graphNodes.get(chunk.getParent());
    if (node == null || node.isMethod()) return;
    if (node.clusterId() != null) chunk.getMetadata().put(GraphMetadata.LEIDEN_CLUSTER_ID, node.clusterId());
    chunk.getMetadata().put(GraphMetadata.LEIDEN_WEIGHT, String.valueOf(node.weight()));
}
```

## 3. Implementation (TDD)

**Schritt 1 — JavaCodeGraphBuilder (reiner Builder):**
1. Imports entfernen: `SpringPreWalkEvent`, `VetoRegistry`, `PrjXPConfig`, `ProjectDefinition`,
   `GraphWeighter`, `EventListener`, `Order`, `Files`.
2. Felder `graphWeighter`, `vetoRegistry`, `weighted` entfernen → Lombok-Konstruktor ist danach
   `JavaCodeGraphBuilder(JavaFQNamesMapper, JavaParserFactory)`.
3. `setRootDir(...)` und `onPreWalk(...)` entfernen; `weightedGraph()`-Override entfernen.
4. `beginRun()` ersetzen durch:
   ```java
   @Override
   public void beginRun(Path projectRoot) {
       nodes.clear(); edges.clear(); calls.clear(); constructorCalls.clear();
       methodIndex.clear(); simpleNameToFqn.clear();
       this.rootDir = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
   }
   ```
5. Klassen-Javadoc anpassen: Host treibt `beginRun/process/build`, Gewichtung im Coordinator.

**Schritt 2 — JavaCodeChunker:**
1. Feld `JavaCodeGraphBuilder` → `CodeGraphCoordinator`; Import ergänzen, alten Import entfernen.
2. `graphNodes()`:
   ```java
   private Map<String, GraphNode> graphNodes() {
       return codeGraphCoordinator.weightedGraph().map(CodeGraph::nodeById).orElse(Map.of());
   }
   ```
3. `applyGraphMetadata` unverändert lassen (stempelt weiter die Ratings für Java-Chunks).

**Schritt 3 — ChunkProcess:**
1. Feld `LanguagePackRegistry` → `CodeGraphCoordinator codeGraphCoordinator`; Imports
   `LanguagePack`, `LanguagePackRegistry`, `CodeGraphBuilder` entfernen.
2. In `executeForProject` direkt nach `eventPublisher.publishEvent(...)`:
   ```java
   codeGraphCoordinator.beginRun(pd);
   ```
3. `weightedGraph()` ersetzen durch:
   ```java
   private CodeGraph weightedGraph() {
       return codeGraphCoordinator.weightedGraph().orElse(null);
   }
   ```
4. In `handlePath` vor dem Stream `final Map<String, GraphNode> graphNodes = weightedGraphNodes();`
   holen und im `.map(chunk -> { ... })` nach dem Rebase
   `enrichWithLeiden(chunk, graphNodes);` aufrufen.
5. `enrichWithLeiden` generisch machen:
   ```java
   private void enrichWithLeiden(PxChunk chunk, Map<String, GraphNode> graphNodes) {
       if (chunk == null || graphNodes.isEmpty()) return;
       String nodeId = chunk.getMetadata().get(GraphMetadata.GRAPH_NODE);
       if (nodeId == null || nodeId.isBlank()) nodeId = chunk.getParent();
       if (nodeId == null) return;
       GraphNode node = graphNodes.get(nodeId);
       if (node == null || node.isMethod()) return;
       if (!chunk.getMetadata().containsKey(GraphMetadata.LEIDEN_CLUSTER_ID) && node.clusterId() != null) {
           chunk.getMetadata().put(GraphMetadata.LEIDEN_CLUSTER_ID, node.clusterId());
       }
       chunk.getMetadata().put(GraphMetadata.LEIDEN_WEIGHT, String.valueOf(node.weight()));
   }
   ```
6. `executeForFiles` bleibt unverändert (kein Graph).

**Schritt 4 — Tests anpassen:**
- `JavaCodeGraphBuilderTest`:
  - Konstruktor: `new JavaCodeGraphBuilder(mapper, new JavaParserFactory())`.
  - `builder.setRootDir(root)` ersetzen: `buildAll()` beginnt mit `builder.beginRun(root)`.
  - Alle `builder.beginRun()` → `builder.beginRun(root)` (bzw. `beginRun(null)` im
    `build_withoutRootDir_usesAbsoluteFilePaths`-Test).
  - Tests `weightedGraph_emptyBeforeOnPreWalk_presentAfter` und
    `onPreWalk_missingRootDir_doesNotThrow` löschen (Gewichtung/Walk sind jetzt Host-Aufgabe).
- `JavaCodeChunkerGraphMetadataTest`:
  - `@Autowired JavaCodeGraphBuilder graphBuilder` → `@Autowired CodeGraphCoordinator coordinator`.
  - **Event-Publish beibehalten** (er füllt den `JavaFQNamesMapper`), danach
    `coordinator.beginRun(pd)` ergänzen — nicht ersetzen.
  - Live-Test: `graphBuilder.beginRun()` → `coordinator.clear()`.
- `ChunkProcessTest`, `ChunkProcessExecuteForFilesTest`, `AstNeighboursArtifactTest`:
  - Letztes Konstruktorargument `registry` ersetzen durch
    `new CodeGraphCoordinator(registry, noVeto(), new LeidenWeighter())`.
  - Import `de.spraener.prjxp.chuno.code.CodeGraphCoordinator` und
    `de.spraener.prjxp.common.language.LeidenWeighter` ergänzen.
  - Fake-Builder in `ChunkProcessTest`/`AstNeighboursArtifactTest` dürfen unverändert bleiben
    (`matches=false`, `build()` liefert den Graph).

**Schritt 5 — Verifikation:** `./gradlew :chunk-norris:test` grün, Coverage ≥ 80 %.

## 4. Definition of Done

- Kein `SpringPreWalkEvent`-Listener und kein Eigen-Walk mehr im Java-Builder.
- `JavaCodeChunker` und `ChunkProcess` kennen nur noch den Coordinator.
- Ein Projekt mit zwei Fake-Packs erzeugt einen gemergten Graphen im `graph.json`.
- Post-Walk-Chunks und Main-Walk-Chunks erhalten `leiden_*` sprachunabhängig.
- `executeForFiles` stempelt weiterhin keine Graph-Metadaten.
