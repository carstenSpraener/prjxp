# lp-gdscript — GDScript / Godot 4 Language Pack

Language pack plugin for **GDScript** (Godot 4) for the prjxp retrieval stack.
GDScript is chunked line/indentation-based (no ANTLR, no parser).

## Standalone project

This is a **standalone Gradle project** — it is *not* part of the prjxp root build.
It consumes the host API `de.spraener.prjxp:prjxp-common` from the **local Maven
repository** (`mavenLocal`). Before building, publish it from the prjxp root:

```bash
# from the prjxp root
./gradlew :prjxp-common:publishToMavenLocal
```

## Layout

```
lp-gdscript/
├── build.gradle
├── settings.gradle
├── gradlew, gradlew.bat, gradle/wrapper/   # Gradle wrapper (copied from lp-csharp)
└── src/
    ├── main/java/de/spraener/prjxp/lpgdscript/   # the language pack (Phase 02+)
    └── test/java/de/spraener/prjxp/lpgdscript/   # tests
```

## Build

```bash
cd lp-gdscript
./gradlew build
```

The build produces `lp-gdscript/build/libs/lp-gdscript-plugin.jar`. Copy it into the
host's `./language-packs/` directory to install it:

```bash
cp lp-gdscript/build/libs/lp-gdscript-plugin.jar ./language-packs/
```

In the container the directory is mounted at `/app-source/language-packs` and the JAR is
loaded at startup — it is never baked into the image. Override the directory with
`PRJXP_LANGUAGE_PACKS_DIR`.

## Code graph

The pack exposes a `CodeGraphBuilder` (`GdscriptCodeGraphBuilder`) via
`LanguagePack#codeGraph()`, so the host's `CodeGraphCoordinator` drives it. It is
hand-written (no parser): it consumes the shared `GdscriptStructureScanner` model and
emits node ids byte-identical to the chunker's (via `GdscriptMemberIds`), which is what
lets the host map chunk → node.

* **Nodes:** one type node per class (id = the `class_name`, else the file base name,
  rebased onto the project-relative path when there is no `class_name`) and one method
  node per `func` (id = `baseId.name(params)`).
* **Edges:** `CONTAINS` (type → each `func`), and the resolved structural edges
  `EXTENDS` (all three forms: bare name, `"res://x.gd"`, `"rel/x.gd"`), `IMPORT`
  (`preload`/`load` with a static `.gd` path), `FIELD`, `PARAM` and `RETURN` (typed
  annotations only). There is no `IMPLEMENTS`, `GENERIC_ARG` or `ANNOTATION` edge.
* **`CALL` resolution** is precision-first, in four stages: (1) `foo()`/`self.foo()` in
  the own class and `super.foo()` in the `extends` chain, (2) `x.foo()` via the receiver's
  declared type, (3) `X.new(...)`/`preload("…").new(...)` → the `_init` func or the type
  node, (4) an enabled autoload singleton (from `project.godot`) when its `.gd` file is
  part of the run. An ambiguous or unresolvable site yields **no** edge — never a guessed
  one.
* **`graph_node` stamping:** the chunker stamps `graph_node` on the `header` and `func`
  chunks (equal to their own id); `fields`/`funcDoc`/`misc` chunks carry none.
* **Weighting is the host's job:** the host (`CodeGraphCoordinator` + `LeidenWeighter`)
  computes the Leiden `clusterId`/`weight` and stamps `leiden_cluster_id`/`leiden_weight`
  onto the type chunks. The plugin never weights.

### Known limitations (documented, not fixed)

1. **Engine types never resolve** (`Node`, `Vector2`, …) — they are expected to stay
   unresolved and produce no edge.
2. **Untyped receivers** produce no `CALL` edge (a `var x = …` without a type annotation
   cannot be resolved).
3. **Dynamic constructs** (`get_node(…)`, `Callable`, indexers, null-safe `?`, longer
   `a.b.c()` chains) are skipped.
4. **Autoload singletons** resolve only when their `.gd` file is part of the run.
5. A reference that is plausibly in-project but unresolved is logged as a **warning**
   (deduped per file + reference) — it never fails the run.

## Golden rules

- **Never bundle `de.spraener.prjxp.**` or `org.slf4j.**` into the plugin JAR.**
  The host provides the API and logging with parent-first class delegation; a
  bundled copy would break class identity and the plugin is rejected at load.
  `prjxp-common` is therefore a `compileOnly` dependency, and `shadowJar`
  excludes `de/spraener/prjxp/common/**` and `org/slf4j/**`.
- The deliverable is `build/libs/lp-gdscript-plugin.jar` for `./language-packs`.
