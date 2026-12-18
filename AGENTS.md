# AGENTS.md

## Build & Test Commands

- Full build: `./gradlew build`
- Single module test: `./gradlew :chunk-norris:test`
- Run app: `./gradlew :chunk-norris:run` or `:tibed:run`, `:golden-retriever:run`, `:mcp-server:run`, `:docpipe:run`
- Shadow JAR (fat jar): `./gradlew :chunk-norris:shadowJar`
- No separate lint/typecheck tasks; compilation errors surface during `build`.

## Architecture

Gradle multi-project with version catalog (`gradle/libs.versions.toml`). Modules:

- **prjxp-common** – shared `PxChunk` data model and utilities; dependency of all other modules.
- **lucene-store** – Lucene-based chunk storage (`LucenePxChunkDao`) and LangChain4j embedding store, exposed as a Spring Boot auto-configuration; used by tibed, golden-retriever and mcp-server.
- **chunk-norris** – CLI chunking framework; outputs JSONL. Extensible via Java SPI (`META-INF/services/de.spraener.chuno.ChunkerBroker`). Main class: `de.spraener.prjxp.chuno.ChunkNorris`.
- **tibed** – batch embedding engine; reads chunk-norris JSONL, writes to the Lucene index.
- **golden-retriever** – RAG engine with `JavaCodeRetriever`, forest-of-trees enrichment, veto system.
- **mcp-server** – Spring AI MCP server (WebMVC).
- **docpipe** – document processing pipeline.
- **prjxp-launcher** – empty placeholder module (no sources, no build.gradle).
- **encubator/oragel** – experimental/incubator module (not in default `settings.gradle` includes).

All modules use Spring Boot 3.5.x, Lombok, LangChain4j, JUnit 5 + Mockito + AssertJ.

## Search Strategy

- **Always use `prjxp_vectorSearch` first** for any source code search: finding classes, understanding behavior, locating implementations, or exploring the codebase.
- **For full method bodies: follow up with `prjxp_grep` using the exact method signature** (e.g. `"public MClass createMClass"`). Vector search returns skeletons for non-hit methods by design; grep on a hit chunk includes the complete implementation.
- `grep` and file reads are also fallback tools when `prjxp_vectorSearch` returns no valid context ("Es konnte kein valider Kontext erstellt werden").

## Conventions

- Dependencies managed exclusively via `gradle/libs.versions.toml` bundles (`langchain-stack`, `test-bundle`, `conversion`, etc.). Never add ad-hoc version strings in subproject `build.gradle`.
- Tests do **not** force `java.awt.headless`: the JVM auto-detects (headless on CI runners without a display, display on developer machines). Forcing `false` broke AWT/PDFBox rendering tests on headless CI.
- Chunk-Norris shadow JAR merges Spring metadata files; if adding new Spring auto-configurations, verify the `shadowJar` transform block in `chunk-norris/build.gradle`.
- Zero manual Javadoc by design; documentation is generated via the tool's own retrieval pipeline.
- `.env` file at root for runtime secrets (dotenv-java loads it); never commit real values.
- **Embedding models are per project.** `prjxp.embedding` is only the default for projects that declare nothing; a project declares `embeddingModel`, `embeddingType`, `embeddingApiBaseURL`, `embeddingApiKey`, `embeddingDimension`, `embeddingTimeout`, `embeddingQueryPrompt` in its `prjxp.yaml`. Never inject the global `EmbeddingModel` bean into an ingest or query path — resolve it through `ProjectEmbeddingModelResolver` (or `HubProjectRegistry.embeddingModelOf`) so documents and queries of one project always share a vector space. `null` means "inherit"; `""` for `embeddingQueryPrompt` means "explicitly no prefix" (bge-m3/e5) and must survive parser, writer and REST.
- **Semantic-graph participation is opt-in.** A Language Pack that should contribute nodes to the semantic graph must override `LanguagePack#isSemanticGraphNode(mimeType, metadata)` (default `false`); the host asks the `LanguagePackRegistry` by MIME and falls back to `SourceMimes.DOC_MIMES` only when no pack claims it. Choose the frame level (Java/TS `classFrame`, COBOL `program`, JCL `job`, PL/I `procedure`). kNN/Leiden parameters (`threshold`, `k`, `gamma`, `requireMutual`) stay host configuration, never in a pack.
- A successful ingestion writes `index-meta-<project>.json` next to the Lucene index (model + dimension). The hub blocks the search of a project whose configured model differs from that meta — a model change always requires a full reindex of that project.

</content>