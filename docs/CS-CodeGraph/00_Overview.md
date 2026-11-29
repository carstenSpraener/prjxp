# Task: Code-Graph für das C# Language-Pack

Branch: `cs-code-graph` (ausgehend von `development`)

## Ausgangslage

Der Host ist seit dem Language-Pack-Graph-Feature fertig:

- `LanguagePack#codeGraph()` ist eine optionale Capability (`Optional<CodeGraphBuilder>`).
- `CodeGraphCoordinator` treibt alle Builder mit **einem** Walk, gewichtet **pro Sprache**
  und mergt die Graphen (`java:c0`-Präfix bei Mehrsprachigkeit).
- `ChunkProcess` schreibt `graph.json` + `ast-neighbours.json` und reichert Chunks
  sprachunabhängig über `graph_node` → `leiden_cluster_id`/`leiden_weight` an.
- Plugin-Builder werden im isolierenden Class-Loader geladen und beim Start validiert.

Für C# fehlt nur der Builder im Plugin `lp-csharp` — plus zwei kleine Randpunkte
(`graph_node`-Metadaten im C#-Chunker, Dot-ID-Gruppierung im Graph-Tool).

## Vorhandene Bausteine im C#-Pack

- **ANTLR-Grammatik** `lp-csharp/src/main/antlr/.../CSharp.g4` (Roslyn-basiert) mit
  `base_list`, `using_directive`, `type`, `member_declaration`, `argument_list`,
  `object_creation_expression`.
- **`CSharpCodeChunker`** walkt den Parse-Tree bereits vollständig: Namespaces, Typen
  (class/struct/interface/record/union), Delegates, Enums, Felder, Methoden,
  Konstruktoren, Properties, Events, Indexer. Die Scope-/FQN-Helfer
  (`currentNamespace`, `typeNames`, `fqn()`, `relFile`) sind wiederverwendbar.
- **Chunk-IDs sind bereits Graph-tauglich:**
  - Typ: `Namespace.Outer.Nested`
  - Member: `Namespace.Type.Method(int a, int b)` (Punkt-getrennt, Parameter als Text)
- **Plugin-Build:** `buildLpCsharpPlugin` (Root) published `prjxp-common` nach mavenLocal
  und baut `lp-csharp/build/libs/lp-csharp-plugin.jar`; `chunk-norris` staged das JAR für
  `CSharpPluginEndToEndTest`.

## Entscheidungen

| Punkt | Entscheidung |
|---|---|
| Builder-Ort | `lp-csharp` (Plugin), `implements CodeGraphBuilder` aus `prjxp-common` |
| Node-IDs | **identisch zu den Chunk-IDs** (Typ-FQN bzw. `Type.Member(params)`), `language="csharp"` |
| Members | Typen, Methoden, Konstruktoren (Properties/Fields als Kantenquelle, keine eigenen Nodes in v1) |
| `isMethod` | `true` für Methoden/Konstruktoren, `false` für Typen |
| Kanten v1 | `CONTAINS`, `EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`, `GENERIC_ARG`, `ANNOTATION` |
| Kanten v2 | `CALL` precision-first (keine Kante bei Unsicherheit) |
| Usings | `using static X.Y.Type` + Alias werden auf Typen aufgelöst; reine Namespace-Usings dienen der Namensauflösung, erzeugen **keine** `IMPORT`-Kante in v1 |
| Typauflösung | projektweiter Simple-Name→FQN-Index; mehrdeutig → keine Kante |
| Partielle Klassen | Node-Dedupe per ID (erste Datei gewinnt); Member-Kanten aller Dateien bleiben erhalten |
| Gewichtung | Host (`CodeGraphCoordinator`), Builder liefert **rohen** Graphen |
| Chunk-Metadaten | `CSharpCodeChunker` setzt `graph_node` für typeFrame-/Member-Chunks |
| Graph-Tool | `classNameOf` muss auch Punkt-IDs (`Type.Method(...)`) auf den Typ reduzieren |

## Phasen

| Phase | Inhalt | Abhängigkeit |
|---|---|---|
| 01_Builder_And_Nodes | Builder-Skelett, Typ-/Member-Nodes, `CONTAINS`, `graph_node`-Stamping, `codeGraph()` im Pack, E2E-Graph-Artefakt | — |
| 02_Symbols_And_Structural_Edges | Projekt-Symbolindex, Usings/Aliase, `EXTENDS`/`IMPLEMENTS`/`FIELD`/`PARAM`/`RETURN`/`GENERIC_ARG`/`ANNOTATION` | 01 |
| 03_Call_Edges | Precision-first `CALL`-Kanten (this/base/new/static/lokale typisierte Variablen) | 02 |
| 04_Graph_Tool_And_Verification | `classNameOf`-Fix im mcp-server, C#-Doku, Plugin-JAR + E2E + vollständiger Build | 01–03 |

Phase 01+02 ergeben einen produktiv nutzbaren Graphen (Cluster, `graphFile`, `graphNode`,
Nachbarschaften). Phase 03 verbessert die Nachbarschaftsqualität, ist aber der teuerste Teil.

## Wichtige Befehle

```bash
# Host-API für den Standalone-Plugin-Build veröffentlichen
./gradlew :prjxp-common:publishToMavenLocal

# Plugin bauen/testen
cd lp-csharp && ./gradlew test shadowJar

# Host-E2E mit echtem Plugin-JAR
./gradlew :chunk-norris:test --tests '*CSharpPluginEndToEndTest'

# Voller Build
./gradlew build
```

## Wichtige Verträge (Host, unverändert)

```java
public interface CodeGraphBuilder {
    boolean matches(File f);
    void beginRun(Path projectRoot);
    void process(File f);
    CodeGraph build();
}

public record CodeGraph(List<GraphNode> nodes, List<GraphEdge> edges) { }
public record GraphNode(String id, String file, String language, boolean isMethod,
                        String clusterId, double weight) { }
public record GraphEdge(String source, String target, EdgeType type, boolean external) { }
public enum EdgeType { IMPORT, EXTENDS, IMPLEMENTS, FIELD, PARAM, RETURN, CALL,
                       CONTAINS, GENERIC_ARG, ANNOTATION }
```

```java
// GraphMetadata
GRAPH_NODE = "graph_node"; LEIDEN_CLUSTER_ID = "leiden_cluster_id";
LEIDEN_WEIGHT = "leiden_weight";
```

## Nicht-Ziele

- Keine Änderungen am Host-Coordinator oder am Graph-Serialisierungsformat.
- Keine CALL-Kanten über `var`, Extension Methods oder LINQ (precision-first: lieber keine Kante).
- Keine Namespace-Pseudo-Nodes und keine `IMPORT`-Kanten aus reinen Namespace-Usings.
- Keine Property-/Field-Nodes in v1.
