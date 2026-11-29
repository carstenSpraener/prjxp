# Phase 02: Symbolauflösung & strukturelle Kanten

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Projektweite C#-Typauflösung (Namespaces, Usings, Aliase) und die
  strukturellen Graph-Kanten: `EXTENDS`, `IMPLEMENTS`, `FIELD`, `PARAM`, `RETURN`,
  `GENERIC_ARG`, `ANNOTATION`. Precision-first: unauflösbare/mehrdeutige Namen erzeugen
  **keine** Kante.
* **Target Files to Create/Modify:**
    * Modify: `lp-csharp/src/main/java/de/spraener/prjxp/lpcsharp/CSharpCodeGraphBuilder.java`
    * Modify: `lp-csharp/src/test/java/de/spraener/prjxp/lpcsharp/CSharpCodeGraphBuilderTest.java`

**File Scope (READ-ONLY):** die zwei Dateien oben sowie
`lp-csharp/src/main/antlr/de/spraener/prjxp/lpcsharp/grammar/CSharp.g4` (nur diese drei).

## 2. Inline Required Context (Contracts & Signatures)

```java
// Host-Modell
public record CodeGraph(List<GraphNode> nodes, List<GraphEdge> edges) { }
public record GraphNode(String id, String file, String language, boolean isMethod,
                        String clusterId, double weight) { }
public record GraphEdge(String source, String target, EdgeType type, boolean external) { }
public enum EdgeType { IMPORT, EXTENDS, IMPLEMENTS, FIELD, PARAM, RETURN, CALL,
                       CONTAINS, GENERIC_ARG, ANNOTATION }
```

```antlr
// CSharp.g4 — relevante Regeln (Auszug, exakte Namen)
using_directive
  : 'global'? 'using' ('static' | ('unsafe'? name_equals))? type ';' ;
name_equals      : identifier_name '=' ;
name             : alias_qualified_name | simple_name | name '.' simple_name ;
simple_name      : generic_name | identifier_name ;
generic_name     : IDENTIFIER_TOKEN type_argument_list ;
type_argument_list : '<' (type (',' type)*)? '>' ;

base_list   : ':' base_type (',' base_type)* ;
base_type   : primary_constructor_base_type | simple_base_type ;
simple_base_type : type ;

class_declaration     : ... IDENTIFIER_TOKEN type_parameter_list? parameter_list? base_list? ... ;
interface_declaration : ... IDENTIFIER_TOKEN type_parameter_list? parameter_list? base_list? ... ;
record_declaration    : ... IDENTIFIER_TOKEN ... base_list? ... ;
struct_declaration    : ... IDENTIFIER_TOKEN ... base_list? ... ;
union_declaration     : ... IDENTIFIER_TOKEN ... base_list? ... ;
enum_declaration      : ... 'enum' IDENTIFIER_TOKEN base_list? ... ;

field_declaration      : ... type variable_declaration ';' ;
event_field_declaration: ... 'event' variable_declaration ';' ;
property_declaration   : ... type explicit_interface_specifier? IDENTIFIER_TOKEN ... ;
method_declaration     : ... type explicit_interface_specifier? IDENTIFIER_TOKEN
                          type_parameter_list? parameter_list ... ;
constructor_declaration: ... IDENTIFIER_TOKEN parameter_list ... ;
delegate_declaration   : ... 'delegate' type IDENTIFIER_TOKEN type_parameter_list? parameter_list ... ;
attribute_list         : '[' ... attribute (',' attribute)* ']' ;
attribute              : name attribute_argument_list? ;
```

```java
// Vorhandene Builder-Struktur aus Phase 01 (nicht neu erfinden)
public class CSharpCodeGraphBuilder implements CodeGraphBuilder {
    private final List<GraphNode> nodes = new ArrayList<>();
    private final List<GraphEdge> edges = new ArrayList<>();
    private Path rootDir;
    private String currentNamespace = "";
    private final Deque<String> typeNames = new ArrayDeque<>();
    // process(...) walkt compilation_unit/member_declaration/type bodies
    // build() dedupliziert Nodes/Edges und berechnet `external`
}
```

## 3. Implementation (TDD)

**Schritt 1 — Tests zuerst (rot) in `CSharpCodeGraphBuilderTest`:**

Fixture (mehrere Dateien im selben `@TempDir`):

```csharp
// Model.cs
namespace Acme.Model { public class User { } public class Order { } }

// Base.cs
namespace Acme { public class BaseService { } public interface IRepo { } }

// Service.cs
using Acme.Model;
namespace Acme.Services
{
    public class Service : BaseService, IRepo
    {
        private User user;
        public Service(User u) { this.user = u; }
        public User Load(int id) { return user; }
    }
}
```

Assertions:
1. `EXTENDS`: `Acme.Services.Service → Acme.BaseService` (erster Base-Typ).
2. `IMPLEMENTS`: `Acme.Services.Service → Acme.IRepo` (weitere Base-Typen).
3. `FIELD`: `Acme.Services.Service → Acme.Model.User`.
4. `PARAM`: `Acme.Services.Service.Service(Acme.Model.User u) → Acme.Model.User`
   **und** `Acme.Services.Service.Load(int id) → int` wird NICHT erzeugt (predefined).
5. `RETURN`: `Acme.Services.Service.Load(int id) → Acme.Model.User`.
6. Interface-Vererbung: `interface IChild : IRepo` → `EXTENDS` (nicht `IMPLEMENTS`).
7. Alias: `using M = Acme.Model;` + `M.User` → `Acme.Model.User`.
8. `using static Acme.Model.User;` erzeugt eine `IMPORT`-Kante? **Nein** — gemäß
   Overview werden Usings nur zur Auflösung genutzt; keine `IMPORT`-Kante.
9. Mehrdeutigkeit: zwei Typen `Thing` in verschiedenen Namespaces, Referenz ohne Using
   → **keine** Kante (precision-first).
10. `GENERIC_ARG`: `List<User>` im Feldtyp → `GENERIC_ARG`-Kante auf `Acme.Model.User`.
11. `ANNOTATION`: Projekt-Attribut `[MyAttr]` (im Fixture deklariert) → `ANNOTATION`-Kante;
    unbekanntes/externes Attribut → keine Kante.

**Schritt 2 — Symbolindex einführen:**

Neue Builder-Felder:
```java
private final Map<String, Set<String>> simpleNameToFqns = new LinkedHashMap<>();
private final Set<String> declaredFqns = new LinkedHashSet<>();
private final List<RawEdge> rawEdges = new ArrayList<>();
private final Map<String, FileScope> fileScopes = new LinkedHashMap<>(); // je process()-Aufruf
private record FileScope(String namespace, List<String> usings, Map<String, String> aliases) {}
private record RawEdge(String source, String rawTarget, EdgeType type, FileScope scope) {}
```

- Bei jedem `process(File)`:
  - Usings einsammeln:
    - `using Acme.Model;` → `usings += "Acme.Model"`.
    - `using M = Acme.Model;` → `aliases.put("M", "Acme.Model")`.
    - `using static Acme.Model.User;` → `usings += "Acme.Model.User"` (für statische Member).
  - Jede deklarierte Type-FQN in `declaredFqns` + `simpleNameToFqns` (Simple Name → Set).
  - Anstelle direkt `GraphEdge` zu erzeugen: `rawEdges.add(new RawEdge(source, rawTypeText, type, scope))`.

**Schritt 3 — Kanten sammeln (im Walk):**

- **Base-List** je Typ:
  - `class`/`record`/`struct`/`union`: erster `base_type` → `EXTENDS`, alle weiteren → `IMPLEMENTS`.
  - `interface`: alle `base_type` → `EXTENDS`.
  - `enum`: alle `base_type` → `IMPLEMENTS`.
  - `primary_constructor_base_type`: den `type`-Teil verwenden.
- **FIELD**: `field_declaration.type`, `event_field_declaration.variable_declaration.type`,
  `property_declaration.type` → `FIELD` (Source = Typ-FQN).
- **PARAM/RETURN**: `method_declaration`/`delegate_declaration`/`constructor_declaration`:
  - Return-Typ (nicht `void`, nicht predefined) → `RETURN` (Source = Member-ID).
  - Jeder Parameter-Typ → `PARAM`.
  - `ref`/`out`/`in`/Nullable `?`/Pointer `*`/Array `[]` vor der Auflösung normalisieren.
- **GENERIC_ARG**: aus jedem `type_argument_list` des Deklarationstyps und der Parameter
  (erste Ebene) → `GENERIC_ARG`.
- **ANNOTATION**: aus jedem `attribute_list` → `attribute.name` (Source = Typ-/Member-ID).

**Schritt 4 — Auflösung in `build()`:**

Auflösungsreihenfolge für einen normalisierten `raw`-Namen:
1. `global::`-Präfix entfernen; `?`, `*`, `[]`, `ref`/`out`/`in` entfernen.
2. Predefined (`int`, `string`, `bool`, `object`, `void`, …) → **skip**.
3. Ist `raw` bereits ein voll qualifizierter Typ in `declaredFqns` → nimm ihn.
4. Erster Segment ist ein Alias → Alias-Ziel + Rest ersetzen, erneut prüfen.
5. `scope.namespace + "." + raw` in `declaredFqns` → nimm ihn.
6. Für jede `using`-Namespace `u`: `u + "." + raw` in `declaredFqns` → nimm ihn.
7. Simple Name (letztes Segment ohne Generics): genau **ein** Treffer in
   `simpleNameToFqns` → nimm ihn; mehrere → **skip** (Warnung optional).
8. Sonst → **skip**.

Danach `GraphEdge(source, resolved, type, false)` erzeugen; `external` wird am Ende
zentral aus `declaredFqns` berechnet (wie bisher).

**Schritt 5 — Verifikation:**
```bash
./gradlew :prjxp-common:publishToMavenLocal
cd lp-csharp && ./gradlew test
```

## 4. Definition of Done

- Alle elf Testfälle grün; bestehende Phase-01-Tests unverändert grün.
- Keine `IMPORT`-Kanten aus Namespace-Usings; Aliase/`using static` dienen nur der Auflösung.
- Mehrdeutige/unauflösbare Referenzen erzeugen keine Kante.
- `CONTAINS`/Nodes aus Phase 01 bleiben unverändert.
- Coverage ≥ 80 % LINE in `lp-csharp`.
