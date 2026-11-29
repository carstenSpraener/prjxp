# Phase 03: CALL-Kanten (precision-first)

> **STRICT EXECUTION RULES FOR THE AGENT:**
> 1. DO NOT run repository scans (`find_files`, `grep`, `search_code`, `list_dir`).
> 2. Read ONLY the files explicitly listed in the "File Scope" section below.
> 3. All required interfaces/DTOs are provided inline in this document. Do not fetch them from the codebase.
> 4. **MANDATORY FINAL STEP:** As soon as implementation and tests (>= 80% coverage) are green, execute `/compact` IMMEDIATELY.

## 1. Target & Scope

* **Objective:** Methodenaufruf-Kanten (`CALL`) aus dem C#-AST ableiten — bewusst
  precision-first. Nur eindeutig auflösbare Empfänger erzeugen eine Kante; `var`,
  Verkettungen, Extension Methods und LINQ werden übersprungen.
* **Target Files to Create/Modify:**
    * Modify: `lp-csharp/src/main/java/de/spraener/prjxp/lpcsharp/CSharpCodeGraphBuilder.java`
    * Modify: `lp-csharp/src/test/java/de/spraener/prjxp/lpcsharp/CSharpCodeGraphBuilderTest.java`

**File Scope (READ-ONLY):** die zwei Dateien oben sowie
`lp-csharp/src/main/antlr/de/spraener/prjxp/lpcsharp/grammar/CSharp.g4`.

## 2. Inline Required Context (Contracts & Signatures)

```java
public record GraphEdge(String source, String target, EdgeType type, boolean external) { }
// EdgeType.CALL = Methoden-/Konstruktoraufruf
```

```antlr
// CSharp.g4 — Aufruf-Formen (ANTLR kodiert die Linksrekursion als expression-Kinder)
expression
  : ... 
  | expression argument_list                                  // Aufruf:  [expr] '(' args ')'
  | expression ('[' ... ']') bracketed_argument_list          // Indexer: NICHT behandeln
  | expression ('.' | '->') simple_name                       // Member-Zugriff: [expr] '.' name
  | object_creation_expression                                // new Type(...)
  | ... ;
object_creation_expression : 'new' type argument_list? initializer_expression? ;
argument_list              : '(' (argument (',' argument)*)? ')' ;
block                      : ... '{' statement* '}' ;
variable_declaration       : ... type ... variable_declarator ... ;
field_declaration          : ... type variable_declaration ';' ;
property_declaration       : ... type ... IDENTIFIER_TOKEN ... ;
```

```java
// Bestehende Struktur (Phasen 01/02)
public class CSharpCodeGraphBuilder implements CodeGraphBuilder {
    private final List<GraphNode> nodes;
    private final List<GraphEdge> edges;
    private final Deque<String> typeNames;
    private String currentNamespace;
    // build() löst RawEdges auf und berechnet external
}
```

## 3. Implementation (TDD)

**Schritt 1 — Tests zuerst (rot) in `CSharpCodeGraphBuilderTest`:**

Fixture mit `Helper` (`void Value()`, `static void Static()`, ctor) und `Consumer`:

| Fall | Erwartung |
|---|---|
| `void A() { B(); }` unqualifiziert | `CALL Consumer.A() → Consumer.B()` |
| `void C() { this.B(); }` | `CALL` auf `Consumer.B()` |
| `void D() { base.B(); }` bei `class Consumer : Base` | `CALL` auf `Base.B()` |
| `void E() { new Helper().Value(); }` | `CALL` auf `Helper.Value()` |
| `void F() { Helper.Static(); }` | `CALL` auf `Helper.Static()` |
| `void G() { Helper h = new Helper(); h.Value(); }` | `CALL` auf `Helper.Value()` |
| Feld `private Helper helper;` + `helper.Value()` | `CALL` auf `Helper.Value()` |
| Konstruktor `new Helper()` | `CALL` auf Ctor-Node `Helper.Helper()`, sonst Typ-Node `Helper` |
| `void H() { var x = new Helper(); x.Value(); }` | **keine** CALL-Kante |
| `void I() { GetHelper().Value(); }` | **keine** CALL-Kante (Verkettung) |
| Überladung gleicher Arity | **keine** Kante (mehrdeutig) |

Zusätzlich: ein Aufruf auf ein unbekanntes/externes Ziel (`System.Console.WriteLine`) erzeugt
**keine** Kante.

**Schritt 2 — Methodenindex:**

Aus den bereits erzeugten Nodes + `CONTAINS`-Kanten einen Index aufbauen:
```java
Map<String, Map<String, List<CallTarget>>> methodIndexByType;
record CallTarget(String id, int arity) {}
```
`CallTarget.id` ist die Methoden-/Konstruktor-Node-ID, `arity` die Anzahl Parameter.
Einträge für Methoden und Konstruktoren, gruppiert nach Container-FQN und Name.

**Schritt 3 — Aufrufe sammeln:**

Im Walk über Methoden-/Konstruktor-Bodies (`block`/`arrow_expression_clause`):
1. **Alle `expression`-Kontexte mit `argument_list() != null`** rekursiv einsammeln
   (`ParserRuleContext.getRuleContexts` / Kinderwalk; keine Repository-Scans).
2. Pro Aufruf:
   - `name = ctx.simple_name() != null ? ctx.simple_name().getText() : null`
     (bei `new` stattdessen `object_creation_expression` separat behandeln).
   - `receiver = ctx.expression(0)` (kann null sein).
   - `arity = ctx.argument_list().argument().size()`.
3. Empfänger-Typ bestimmen (`rawReceiver`, noch unaufgelöst):
   - `receiver == null` → Container-FQN.
   - `receiver.getText().equals("this")` → Container-FQN.
   - `"base"` → erster `EXTENDS`-Typ des Containers (aus den Base-List-Infos).
   - `object_creation_expression` → dessen `type().getText()`.
   - einfacher Name: erst lokale Variable (explizit deklarierter Typ im selben Body),
     dann Feld/Property des Containers (und äußerer Typen), dann Typname.
   - alles andere (`var`, Indexer, Methodenaufruf als Empfänger, `?.`, Lambdas) → **skip**.
4. `RawCall(sourceId, rawReceiver, name, arity, isConstructor)` sammeln; in `build()`
   mit demselben Resolver aus Phase 02 auflösen.
5. Konstruktoraufrufe: jedes `object_creation_expression` im Body erzeugt
   `RawCall(sourceId, typeText, simpleTypeName, arity, true)`.

**Schritt 4 — Auflösung in `build()`:**

- `rawReceiver` über den Phase-02-Resolver zu einem FQN auflösen; unauflösbar → skip.
- Im `methodIndexByType.get(fqn).get(name)`:
  - genau **ein** Kandidat mit passender `arity` → `CALL`-Kante auf `id`.
  - kein oder mehrere Kandidaten → **skip**.
- Konstruktoren: Kandidat `Type.Type(...)`; wenn kein expliziter Ctor-Node existiert,
  Fallback auf den Typ-Node (wie Java).
- Kanten deduplizieren (`source\\0target\\0CALL`); `external` bleibt `false`, da Targets
  nur aus dem Methodenindex (projektintern) stammen.

**Schritt 5 — Verifikation:**
```bash
./gradlew :prjxp-common:publishToMavenLocal
cd lp-csharp && ./gradlew test
```

## 4. Definition of Done

- Alle CALL-Testfälle grün; `var`/Verkettung/Extension Methods erzeugen keine Kante.
- Bestehende Phasen-01/02-Tests bleiben grün.
- Keine neuen Node-Typen, keine Änderung am Host.
- Coverage ≥ 80 % LINE in `lp-csharp`.
