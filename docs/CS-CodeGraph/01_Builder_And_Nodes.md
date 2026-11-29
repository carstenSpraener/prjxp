# Phase 01: C# Graph-Builder, Nodes & CONTAINS

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Das `lp-csharp`-Plugin liefert erstmals einen `CodeGraphBuilder`:
  Typ-/Methoden-/Konstruktor-Nodes, `CONTAINS`-Kanten, identische IDs wie die Chunk-IDs.
  Zusätzlich setzt der C#-Chunker `graph_node`, damit der Host `leiden_*` anreichern kann.
* **Target Files to Create/Modify:**
    * Create: `lp-csharp/src/main/java/de/spraener/prjxp/lpcsharp/CSharpMemberIds.java`
    * Create: `lp-csharp/src/main/java/de/spraener/prjxp/lpcsharp/CSharpCodeGraphBuilder.java`
    * Create: `lp-csharp/src/test/java/de/spraener/prjxp/lpcsharp/CSharpCodeGraphBuilderTest.java`
    * Modify: `lp-csharp/src/main/java/de/spraener/prjxp/lpcsharp/CSharpCodeChunker.java`
    * Modify: `lp-csharp/src/main/java/de/spraener/prjxp/lpcsharp/CSharpLanguagePack.java`
    * Modify: `lp-csharp/src/test/java/de/spraener/prjxp/lpcsharp/CSharpLanguagePackProviderTest.java`
    * Modify: `chunk-norris/src/test/java/de/spraener/prjxp/chuno/CSharpPluginEndToEndTest.java`

**File Scope (READ-ONLY):** ausschließlich die sieben Dateien oben.

## 2. Inline Required Context (Contracts & Signatures)

```java
// prjxp-common: CodeGraphBuilder (finaler Vertrag)
public interface CodeGraphBuilder {
    boolean matches(File f);
    void beginRun(Path projectRoot);
    void process(File f);
    CodeGraph build();
}

public record CodeGraph(List<GraphNode> nodes, List<GraphEdge> edges) { }
public record GraphNode(String id, String file, String language, boolean isMethod,
                        String clusterId, double weight) {
    public static GraphNode type(String fqn, String file, String language);
    public static GraphNode method(String fqnSignature, String file, String language);
}
public record GraphEdge(String source, String target, EdgeType type, boolean external) { }
public enum EdgeType { IMPORT, EXTENDS, IMPLEMENTS, FIELD, PARAM, RETURN, CALL,
                       CONTAINS, GENERIC_ARG, ANNOTATION }
// GraphMetadata.GRAPH_NODE = "graph_node"
```

```java
// prjxp-common: PxFileType
boolean matches(File f)   // PxFileType.C_SHARP_CODE.matches(f) für .cs
```

```java
// CSharpLanguagePack (IST)
public class CSharpLanguagePack implements LanguagePack {
    public static final String LANGUAGE = "csharp";
    private final CSharpCodeChunker chunker = new CSharpCodeChunker();
    private volatile CSharpRetriever retriever = new CSharpRetriever();
    private final CSharpFileViewProvider fileViewProvider = new CSharpFileViewProvider();

    @Override public String language() { return LANGUAGE; }
    @Override public String mimeType() { return CSharpCodeChunker.CSHARP_CODE_MIME_TYPE; }
    @Override public Stream<PxChunker> findPxChunkers(File f) { ... }
    @Override public Optional<GoldenRetriever> retriever() { ... }
    @Override public Optional<FileViewProvider> fileViewProvider() { ... }
    @Override public void bind(PxChunkDaoProvider chunkDaoProvider) { ... }
}
```

```java
// CSharpCodeChunker — relevante private Helfer (bleiben semantisch identisch)
private String paramListText(CSharpParser.Parameter_listContext pl)
private String paramListText(CSharpParser.Bracketed_parameter_listContext bpl)
private String paramListText(List<CSharpParser.ParameterContext> params)
private String paramText(CSharpParser.ParameterContext p)

// Chunk-ID-Bildung:
// Typ:    fqn()                                   z. B. "Acme.Outer.Nested"
// Member: container + "." + name + "(" + params + ")"
//         z. B. "Acme.Calculator.Add(int a, int b)"
// emitTypeFrame(...)  -> setId(fqn)
// emitMember(...)     -> setId(id), wobei id = container + "." + idSuffix
```

```java
// Parse-Einstieg (wie im Chunker)
CSharpLexer lexer = new CSharpLexer(CharStreams.fromString(text));
CommonTokenStream tokens = new CommonTokenStream(lexer);
CSharpParser parser = new CSharpParser(tokens);
parser.removeErrorListeners();
CSharpParser.Compilation_unitContext tree = parser.compilation_unit();
```

```java
// chunk-norris E2E: Graph-Artefakt lesen
CodeGraph graph = new CodeGraphIo().read(Path.of(pd.resolvedGraphFile()));
// pd.resolvedGraphFile() leitet sich aus jsonlFile ab (px-chunks.jsonl -> px-chunks.graph.json)
```

## 3. Implementation (TDD)

**Schritt 1 — Tests zuerst (rot):**

1. `CSharpCodeGraphBuilderTest` (neu, keine Spring-Kontexte):
   - Fixture `Calculator.cs` (inline geschrieben) mit Namespace `Acme`, Klasse `Calculator`,
     Feld, Konstruktor, Methode `int Add(int a, int b)`, verschachtelter Klasse `Nested`
     mit `void Run()`.
   - `builder.beginRun(root); builder.process(file); CodeGraph graph = builder.build();`
   - Assertions:
     - Nodes enthalten exakt `Acme.Calculator`, `Acme.Calculator.Calculator()`,
       `Acme.Calculator.Add(int a, int b)`, `Acme.Calculator.Nested`,
       `Acme.Calculator.Nested.Run()`.
     - `CONTAINS`-Kanten: `Acme.Calculator → Acme.Calculator.Add(int a, int b)` und
       `Acme.Calculator.Nested → Acme.Calculator.Nested.Run()`.
     - Alle Methoden-Nodes haben `isMethod() == true`, Typen `false`, `language() == "csharp"`.
     - `file()` ist projekt-relativ (`Calculator.cs`).
   - ID-Alignment-Test: `new CSharpCodeChunker().chunk(file)` sammeln; für jeden
     Typ-/Methoden-Node muss `node.id()` in den Chunk-IDs enthalten sein.
   - `matches()` akzeptiert `.cs`, lehnt `.java` ab; `beginRun(Path)` leert den Zustand.
2. `CSharpLanguagePackProviderTest`: Assertion ergänzen, dass
   `new CSharpLanguagePackProvider().create().codeGraph()` present ist.
3. `CSharpPluginEndToEndTest.csharpProjectIsChunkedToJsonl` erweitern:
   - Nach `executeForProject` existiert `pd.resolvedGraphFile()`.
   - `CodeGraphIo().read(...)` enthält Node `Acme.Calculator` mit `language == "csharp"`.
   - JSONL enthält `graph_node` und `leiden_cluster_id` (Host-Anreicherung).

**Schritt 2 — `CSharpMemberIds` (neu, package-private):**
```java
final class CSharpMemberIds {
    private CSharpMemberIds() {}
    static String paramListText(CSharpParser.Parameter_listContext pl) { ... }
    static String paramListText(CSharpParser.Bracketed_parameter_listContext bpl) { ... }
    static String paramListText(List<CSharpParser.ParameterContext> params) { ... }
    static String paramText(CSharpParser.ParameterContext p) { ... }
}
```
Die Implementierung entspricht **1:1** den heutigen privaten Methoden aus
`CSharpCodeChunker`. Danach im Chunker die privaten Methoden entfernen und durch
`CSharpMemberIds.paramListText(...)` / `paramText(...)` ersetzen.

**Schritt 3 — `CSharpCodeGraphBuilder`:**
```java
public class CSharpCodeGraphBuilder implements CodeGraphBuilder {
    public static final String LANGUAGE = "csharp";
    private final List<GraphNode> nodes = new ArrayList<>();
    private final List<GraphEdge> edges = new ArrayList<>();
    private Path rootDir;

    // Per-Call-State:
    private String currentNamespace = "";
    private final Deque<String> typeNames = new ArrayDeque<>();
    private String absFile;

    @Override public boolean matches(File f) { return PxFileType.C_SHARP_CODE.matches(f); }

    @Override public void beginRun(Path projectRoot) {
        nodes.clear(); edges.clear(); typeNames.clear(); currentNamespace = "";
        this.rootDir = projectRoot == null ? null : projectRoot.toAbsolutePath().normalize();
    }

    @Override public void process(File f) { /* parse + walk, Fehler nur loggen */ }

    @Override public CodeGraph build() { /* dedupe nodes per id, dedupe edges, external berechnen */ }
}
```
Walk (analog zum Chunker):
- `compilation_unit → member_declaration*`; Namespaces (`namespace_declaration` und
  `file_scoped_namespace_declaration`) ändern `currentNamespace`.
- Typen: `class/struct/interface/record/union` und `delegate` und `enum`.
  - Push `IDENTIFIER_TOKEN` auf `typeNames`, FQN = `namespace + "." + typeNames`
    (Punkte, kein `$`).
  - `nodes.add(GraphNode.type(fqn, relFile, LANGUAGE))`.
  - Member der Typen walken: Methoden/Konstruktoren als Nodes + `CONTAINS`.
- Methoden-ID: `container + "." + name + "(" + CSharpMemberIds.paramListText(pl) + ")"`.
- Konstruktoren analog.
- `relFile(File f)`: relativ zu `rootDir`, `/`-Separatoren; bei `rootDir == null` absolut.
- `build()`: Nodes per `id` deduplizieren (erster gewinnt); Edges per
  `source\0target\0type`; `external = !nodeIds.contains(target)`.

**Schritt 4 — Chunker-Metadaten:**
In `emitTypeFrame`:
```java
c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, fqn),
```
In `emitMember` (Member-Chunk, nicht Doc-Chunk):
```java
c -> c.getMetadata().put(GraphMetadata.GRAPH_NODE, id),
```
Import `de.spraener.prjxp.common.graph.GraphMetadata` ergänzen.

**Schritt 5 — Pack:**
```java
private final CSharpCodeGraphBuilder codeGraphBuilder = new CSharpCodeGraphBuilder();

@Override
public Optional<CodeGraphBuilder> codeGraph() {
    return Optional.of(codeGraphBuilder);
}
```

**Schritt 6 — Verifikation:**
```bash
./gradlew :prjxp-common:publishToMavenLocal
cd lp-csharp && ./gradlew test shadowJar
cd .. && ./gradlew :chunk-norris:test --tests '*CSharpPluginEndToEndTest'
```

## 4. Definition of Done

- C#-Graphen enthalten Types + Methods/Constructors mit **chunk-identischen IDs**.
- `CONTAINS`-Kanten sind vorhanden; `language == "csharp"`, relative Dateipfade.
- C#-Chunks tragen `graph_node`; der Host stempelt `leiden_cluster_id`/`leiden_weight`.
- Plugin-JAR baut, E2E-Test grün, Coverage ≥ 80 % im `lp-csharp`-Modul (neue Klasse).
