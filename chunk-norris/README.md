# Chunk-Norris

![Chunk-Norris](doc/images/chunk-norris.jpg)

**Chunk-Norris** is the chunking front of prjxp: a high-performance framework that
decomposes source code, documents and configuration into structured `PxChunk`s.
It is built with extensibility at its core, so specialized chunking logic can be
added without touching the core library.

The result is the input of the whole pipeline: [tibed](../tibed/README.md) embeds
it and [golden-retriever](../golden-retriever/README.md) retrieves it.

## Data output: JSONL

Chunk-Norris processes documents and writes the resulting chunks as **JSONL
(JSON Lines)**:

* **Streamability** — large documents can be processed and read line by line.
* **Compatibility** — each line is a valid JSON object (`PxChunk`), so the output
  pipes directly into other tools, databases or the embedding batch.

## Extensibility

**Language Packs** are the primary way to add a programming language: a
`LanguagePack` bundles everything prjxp needs for one language — the chunking side
(files → `PxChunk`s) and the retrieval side (a `GoldenRetriever`). Java is built in
as Spring beans inside the engine modules; every other language ships as an
**external pack (plugin JAR)** in [`../language-packs`](../language-packs) — C#,
GDScript, Visual Basic, TypeScript, Mathematics, COBOL, JCL and PL/I at the time of
writing. They are loaded at startup into isolating class loaders and become visible
to chunking, retrieval and the grep language filter alike. That directory is the
source of truth: the host scans it, so a dropped-in pack is available without a code
change.

A pack also declares its chunkable file extensions (`LanguagePack#fileExtensions()`);
the host unions them and uses the result as the default `chunoWhiteList` for new and
GitHub-imported projects. The [lp-csharp](../lp-csharp/README.md) module is the
reference implementation: a C# pack shipped as a standalone plugin JAR (own class
loader, private ANTLR runtime, no host classes bundled).

The code packs are graph-capable: they ship a `CodeGraphBuilder` that the host
drives for graph-based re-ranking (Leiden clustering) of their chunks. The same packs
opt their frame-level chunks (`classFrame`, `program`, `job`, `procedure`) into
tibed's semantic graph via `LanguagePack#isSemanticGraphNode(...)`; node selection
lives in the pack, while kNN/Leiden policy stays host configuration.

For finer-grained chunking extensions, Chunk-Norris also uses the classic **Java
ServiceLoader mechanism**:

1. **Implement the broker** — inherit from `AnnotationBasedChunkerBrokerImpl` and
   define your loading logic.
2. **Annotate methods** — mark the actual chunking methods with `@Chunker`.
3. **Register the service** — add your factory to
   `META-INF/services/de.spraener.chuno.ChunkerBroker`.
4. **Automatic integration** — once the JAR is present, Chunk-Norris discovers and
   integrates the new capability.

👉 Full plugin contract: [doc/LanguagePack_Plugin_Guide.md](../doc/LanguagePack_Plugin_Guide.md)

## Intelligent selection logic

You do not need to select a chunker manually. Chunk-Norris identifies the best tool
for the job at runtime: it scans all registered `ChunkerFactory` implementations and,
for a given file type, picks the chunker that declares the **highest priority** for
that format.

## Fun Fact: The Documentation Paradox

You might notice that **prjxp** has absolutely zero manual Javadoc. This is a
deliberate architectural decision.

> "Chunk Norris doesn't need documentation. Chunk Norris **is** the source of it!"

**Chunk-Norris now documents itself.** By using its own specialized
`JavaCodeRetriever` and the enrichment pipeline, the framework generates its own
technical documentation. It does not just process code; it understands its own soul.

![Documentation paradox](doc/images/fun-fact.jpg)

**Documentation is a generation task, not a manual one.**
