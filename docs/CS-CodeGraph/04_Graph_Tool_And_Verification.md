# Phase 04: Graph-Tool-Dot-IDs, Doku & Verifikation

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Die Graph-Aggregation im mcp-server verträgt C#-Methoden-IDs
  (`Namespace.Type.Method(params)` ohne `#`), Dokumentation der C#-Graph-Fähigkeit und
  vollständige Verifikation über Plugin-JAR + Host.
* **Target Files to Create/Modify:**
    * Modify: `mcp-server/src/main/java/de/spraener/prjxp/mcp/FileGraphService.java`
    * Modify: `mcp-server/src/test/java/de/spraener/prjxp/mcp/FileGraphServiceTest.java`
    * Modify: `lp-csharp/README.md`

**File Scope (READ-ONLY):** ausschließlich die drei Dateien oben.

## 2. Inline Required Context (Contracts & Signatures)

```java
// GraphNode
public record GraphNode(String id, String file, String language, boolean isMethod,
                        String clusterId, double weight) { }

// FileGraphService — IST (relevante Stellen)
private List<GraphAggregate> aggregate(List<GraphEdge> edges, boolean incoming, Map<String, GraphNode> byId) {
    for (GraphEdge e : edges) {
        String id = incoming ? e.source() : e.target();
        GraphNode n = byId.get(id);
        ...
        classCounts.merge(classNameOf(id), 1, Integer::sum);
        ...
    }
}

/** A node id's class: method ids ({@code FQN#name}) collapse to their class FQN. */
private String classNameOf(String id) {
    int hash = id.indexOf('#');
    return hash >= 0 ? id.substring(0, hash) : id;
}
```

Java-IDs: `core.A` (Typ), `core.A#foo()` (Methode).
C#-IDs: `Acme.Model.User` (Typ), `Acme.Model.User.Load(int id)` (Methode).

## 3. Implementation (TDD)

**Schritt 1 — Test zuerst (rot) in `FileGraphServiceTest`:**

Neuer fokussierter Test `graphNodeAggregatedCollapsesDotMethodIds`:
- Graph mit Typ-Node `Acme.Model.User` (`isMethod=false`) und Methoden-Nodes
  `Acme.Model.User.Load(int id)`, `Acme.Model.User.Save(int id)` (`isMethod=true`).
- Eingehende `CALL`-Kanten von einem Typ `Acme.Services.Service` auf beide Methoden.
- `service.graphNode("Acme.Services.Service", "demo", null, false, null, ContentLevel.AGGREGATED)`
  → `topClasses()` enthält `Acme.Model.User` mit Count 2, **nicht** die vollen Methoden-IDs
  und nicht `Acme.Model` o. ä.
- Zusätzlich: eine Typ-ID (`Acme.Model.User`) bleibt unverändert (kein Abschneiden am Punkt).

**Schritt 2 — `classNameOf` node-bewusst machen:**

Call-Site anpassen:
```java
String id = incoming ? e.source() : e.target();
GraphNode n = byId.get(id);
...
classCounts.merge(classNameOf(id, n), 1, Integer::sum);
```

Methode ersetzen:
```java
/**
 * Collapses a method id to its declaring type. Java uses {@code FQN#method};
 * C# uses {@code Namespace.Type.Method(params)}. Only known method nodes are
 * collapsed — a type id (or an unresolved external target) is returned unchanged.
 */
private static String classNameOf(String id, GraphNode node) {
    if (node == null || !node.isMethod()) {
        return id;
    }
    int hash = id.indexOf('#');
    if (hash >= 0) {
        return id.substring(0, hash);
    }
    int paren = id.indexOf('(');
    String base = paren >= 0 ? id.substring(0, paren) : id;
    int dot = base.lastIndexOf('.');
    return dot > 0 ? base.substring(0, dot) : base;
}
```

**Schritt 3 — Doku:**

In `lp-csharp/README.md` einen Abschnitt `## Code graph` ergänzen:

```markdown
## Code graph

The pack provides an optional `CodeGraphBuilder` (`CSharpCodeGraphBuilder`) via
`LanguagePack#codeGraph()`. The host drives the lifecycle (`beginRun(projectRoot)` /
`process(file)` / `build()`), weights the raw graph per language and merges it with the
other language packs. Node ids match the chunk ids (`Namespace.Type` /
`Namespace.Type.Method(int a, int b)`), so the host can stamp `graph_node` and the
Leiden rating onto C# chunks.

Edges: `CONTAINS`, `EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`, `GENERIC_ARG`,
`ANNOTATION` and precision-first `CALL`. Unresolved or ambiguous type names produce no
edge.
```

**Schritt 4 — Verifikation:**
```bash
./gradlew :prjxp-common:publishToMavenLocal
cd lp-csharp && ./gradlew test shadowJar
cd .. && ./gradlew :chunk-norris:test --tests '*CSharpPluginEndToEndTest'
./gradlew :mcp-server:test --tests '*FileGraphServiceTest'
./gradlew build
```

## 4. Definition of Done

- Aggregierte Graph-Ansicht gruppiert C#-Methoden unter ihrem Typ.
- Java-Verhalten unverändert (bestehende `FileGraphServiceTest`-Fälle grün).
- `lp-csharp/README.md` beschreibt Graph-Capability und Kanten.
- Plugin-JAR + Host-E2E + vollständiger Build grün; Coverage ≥ 80 %.
