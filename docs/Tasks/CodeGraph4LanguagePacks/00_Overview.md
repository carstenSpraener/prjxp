# Task: Code-Graph als optionale Language-Pack-Capability

Branch: `feature/code-graph-language-packs` (ausgehend von `development`)

## Problem

Der Code-Graph wird heute faktisch nur von Java unterstützt — und das über einen
Sonderweg:

- `JavaCodeGraphBuilder` fährt sich selbst per `@EventListener(SpringPreWalkEvent)`
  und läuft den Projektbaum eigenständig ab.
- `GraphWeighter` steckt im Java-Builder; jede Sprache müsste selbst gewichten.
- `ChunkProcess.weightedGraph()` nimmt nur den **ersten** Pack mit Graphen.
- `JavaCodeChunker` hängt am konkreten `JavaCodeGraphBuilder`.
- `LanguagePackPluginLoader` validiert `codeGraph()` nicht.
- `CodeGraphBuilder.beginRun()` kennt den Projekt-Root nicht → Plugin-Builder können
  keine projekt-relativen Pfade erzeugen.

`LanguagePack#codeGraph()` existiert bereits als `default Optional<CodeGraphBuilder>`
(leer = Sprache kann keinen Graphen bauen). Der Vertrag ist also da; die
**Host-getriebene, sprachunabhängige Umsetzung** fehlt.

## Ziel

Der Host treibt den Lebenszyklus **aller** Pack-Builder generisch:

```
LanguagePackRegistry
   → für jeden Pack: codeGraph() (optional)
      → CodeGraphCoordinator.beginRun(root)
         → ein Files.walk, Veto-Filter, Dispatch an builder.matches(f)
         → builder.process(f) pro Datei
         → builder.build() pro Sprache
         → GraphWeighter.apply(...) PRO SPRACHE
         → Merge zu einem Projekt-Graphen
            → ChunkProcess: graph.json, ast-neighbours.json, leiden_* Metadaten
```

Java ist danach der erste Nutzer des generischen Pfads, kein Sonderfall mehr.

## Entscheidungen

| Punkt | Entscheidung |
|---|---|
| Capability-Form | `LanguagePack#codeGraph()` bleibt die einzige Form; **kein** Capability-Enum/Descriptor |
| Builder-Vertrag | Ziel: `beginRun(Path projectRoot)`, `weightedGraph()` entfällt (Gewichtung = Host) |
| Migration | Übergangsweise Deprecated-Brücken in Phase 01, harter Schnitt in Phase 04 |
| Gewichtung | **Pro Sprache**; Cluster-IDs werden beim Merge mit `<language>:` präfixiert |
| Einsprachig | Genau ein beitragender Graph → **kein** Präfix (Java-only-Artefakte bleiben unverändert) |
| Mehrsprachig | >1 nicht-leerer Graph → alle Cluster-IDs präfixiert, z. B. `java:c0`, `csharp:c1` |
| Merge | Nodes dedupe per `id` (erster gewinnt + Warnung), Edges dedupe per `(source,target,type)`, `external` neu berechnen |
| Graph-Aufbau | Nur Batch-Reindex (`ChunkProcess.executeForProject`); Hub-Live (`executeForFiles`) unverändert |
| Enrichment | Chunker setzt `graph_node`; Host stempelt `leiden_cluster_id`/`leiden_weight` (sprachunabhängig) |
| Plugin-Validierung | `pack.codeGraph()` wird beim Laden ausgeführt → defekter Builder wird beim Start abgelehnt |

## Phasen

| Phase | Inhalt | Abhängigkeit |
|---|---|---|
| 01_Contract_And_Plugin_Validation | Übergangs-Vertrag (`beginRun(Path)` default), Plugin-Validierung, Fixtures | — |
| 02_CodeGraphCoordinator | Neuer Host-Treiber + Merge/Weight/Prefix + Unit-Tests (noch nicht verdrahtet) | 01 |
| 03_Host_Wiring_Java_Decoupling | Java-Builder entkoppeln, ChunkProcess/JavaCodeChunker auf Coordinator, generisches Enrichment | 02 |
| 04_Contract_Cleanup_Docs_Verification | Deprecated-Brücken entfernen, Plugin-Guide/arc42, vollständiger Build + Coverage | 03 |

## Wichtige Fakten (für alle Phasen)

- Modul-Builds: `./gradlew :prjxp-common:test`, `./gradlew :chunk-norris:test`
- Java 21, Spring Boot 3.5.x, JUnit 5 + AssertJ + Mockito.
- Coverage-Anforderung: >= 80 % LINE pro berührtem Modul (JaCoCo-Ratchet im Root-Build).
- `CodeGraph(List<GraphNode> nodes, List<GraphEdge> edges)`, `GraphNode(id,file,language,isMethod,clusterId,weight)`,
  `GraphEdge(source,target,type,external)`; `GraphNode.type(...)`, `GraphNode.method(...)`, `withRating(...)`.
- `GraphMetadata.GRAPH_NODE="graph_node"`, `LEIDEN_CLUSTER_ID="leiden_cluster_id"`, `LEIDEN_WEIGHT="leiden_weight"`.
- `ProjectDefinition#getRootDir()`, `#resolvedGraphFile()`; `VetoRegistry#shouldVeto(Path, ProjectDefinition)`.
- `LanguagePackRegistry#all()` liefert gebaute + Plugin-Packs; pro Sprache können Chunker- und
  Retriever-Hälften coexistieren (nur eine hat ggf. einen Builder → Builder pro Sprache deduplizieren).

## Nicht-Ziele

- Kein inkrementeller Graph-Aufbau im Live-Update.
- Keine Änderung an Graph-Tools (MCP `graph*`) oder am Serialisierungsformat.
- Kein Capability-Descriptor / keine UI-Anzeige der Graph-Fähigkeit.
