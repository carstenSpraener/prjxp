# 2. Architecture Constraints

## 2.1 Platform and Language

| Constraint | Value / Source |
|---|---|
| Language & runtime | **Java 21** (CI: Temurin JDK 21; Docker: `eclipse-temurin:21-jre-jammy`) |
| Framework | **Spring Boot 3.5.x** — used as *starter dependencies only*; the Spring Boot Gradle plugin is **not** applied in modules (see 2.4) |
| Build | Gradle multi-project build (core modules), version `0.9.4-SNAPSHOT`, group `de.spraener.prjxp`; the language-pack plugins are standalone Gradle builds (own wrapper, `prjxp-common` from `mavenLocal`) |
| AI stack | LangChain4j 1.13.x (core, Ollama, OpenAI-compatible, Gemini, MCP client), Spring AI 1.1.x (MCP server WebMVC) |
| Index engine | Apache Lucene 9.12 (KNN float vectors + full-text) — **the only** storage backend |

## 2.2 Dependency Management

- All dependencies are declared **exclusively** in the version catalog
  `gradle/libs.versions.toml` (libraries, plugins and *bundles* such as
  `langchain-stack`, `test-bundle`, `conversion`). **No ad-hoc version strings** in
  sub-project `build.gradle` files (a few explicit exceptions exist, e.g.
  `langchain4j-http-client-jdk`, Handlebars — see [11](11_risks_and_technical_debt.md)).
- Bundles keep module build files short: `langchain-stack` (core + ollama + gemini + openai
  + mcp), `langchain-docparser` (Tika, PDFBox), `conversion` (PDFBox, XDocReport, Flexmark,
  Jsoup), `test-bundle` (JUnit via starter-test + Mockito + AssertJ).

## 2.3 Testing Constraints

- JUnit 5 + Mockito + AssertJ. Tests do **not** force `java.awt.headless`: the JVM
  auto-detects (headless on CI runners without a display, display on developer machines).
  Forcing `false` broke AWT/PDFBox rendering tests on headless CI.
- **JaCoCo coverage ratchets** per module (line covered ratio, verified on `check`):

  | Module | Ratchet |
  |---|---|
  | prjxp-common | 0.87 |
  | chunk-norris | 0.95 |
  | tibed | 0.86 |
  | golden-retriever | 0.92 |
  | lucene-store | 0.83 |
  | docpipe | 0.95 |
  | mcp-server | 0.86 (strict — "DockerHub code lands here") |
  | mcp-proxy | 0.85 |

  Ratchets may only be **raised** (after legacy code got tested), never lowered.
- mcp-server tests run with `prjxp.hub.enabled=true` so that the chunk-norris/tibed
  `CommandLineRunner`s on the hub classpath do not fire during tests.

## 2.4 Packaging Constraint: Shadow JAR, Not Boot Repackage

Modules that are executable (`chunk-norris`, `tibed`, `mcp-server`, `docpipe`) use the
`application` + **shadow** plugins. The Spring Boot Gradle plugin is deliberately *not*
applied, so the fat JAR must merge Spring's metadata files itself:

- `mergeServiceFiles()` (Java SPI — critical for chunker discovery)
- append/merge of `META-INF/spring.handlers`, `spring.schemas`, `spring.tooling`,
  `AutoConfiguration.imports` and the actuator management imports
- `PropertiesFileTransformer` (append) for `META-INF/spring.factories`

> **Rule:** when adding a new Spring auto-configuration, verify the `shadowJar` transform
> block of every module that ships it (AGENTS.md).

Additional packaging rules:

- `application.yaml`/`application.yml` are **excluded** from fat JARs (config comes from
  the deployment environment; in Docker, `application.yaml.docker` is baked in as fallback).
- **Spring DevTools must never end up in a fat JAR** (it would swallow error exit codes).
- `Multi-Release: true` manifest attribute; `zip64=true`.

## 2.5 Storage Constraint

- **Lucene is the only vector store.** ChromaDB and MySQL support were removed
  (commit "Lucene as the only storage"). The index is a plain directory
  (`LUCENE_INDEX_PATH`, default `.prjxp-data/lucene-index`) — no database service,
  no network dependency for storage.
- Consequence: exactly **one writer** per index at a time (Lucene write lock). All
  multi-project pipeline execution is serialized accordingly (see [06](06_runtime_view.md)).
- The vector dimension is fixed **per index** (`LUCENE_VECTOR_DIMENSION`, default 1024). All
  projects share that index, so every project's embedding model must emit the same dimension
  (a project declaring a different `embeddingDimension` fails instead of mixing vector spaces).
- The embedding **model** is per project: `prjxp.embedding.*` is the global default, a project's
  `prjxp.yaml` may override it. Changing a project's model invalidates that project's vectors,
  which is why the hub records the model in `index-meta-<project>.json` and refuses to search a
  project whose configured model differs from the indexed one (see [09](09_design_decisions.md), D18).

## 2.6 AI Model Constraint

- The application **never runs neural inference itself**. Embedding and chat models are
  external HTTP services: OpenAI-compatible endpoints (LM Studio, TEI, …) or Ollama.
  Model selection is configuration-driven: `prjxp.embedding.*` is the global embedding default,
  a project may override it in its `prjxp.yaml` (one model per project, one vector space per
  project); chat models come from `prjxp.chat-models[]`.

## 2.7 Configuration & Secrets

- Runtime configuration: `application.yaml` (Spring) + `.env` file loaded via
  **dotenv-java** (`PrjXPCli.readDotEnv`), and registered by
  `DotEnvEnvironmentPostProcessor` as a `SystemEnvironmentPropertySource` (plus a relaxed
  dotted source for merged word groupings) below the real environment and above config
  files. This makes `PRJXP_EMBEDDING_API_BASE_URL`-style keys bind like real environment
  variables and satisfies `${...}` placeholders; a plain system property would not map to
  the nested `prjxp.embedding.*` fields.
- Per-project configuration: `prjxp.yaml` marker file (name, whitelist, batch size, reset).
- **Never commit real secrets** — `.env.example` is the template; CI injects keys as
  GitHub Actions secrets.

## 2.8 Deployment Platform Constraint

- The Docker image contains **no inference engine**, so it is not tied to a CPU
  architecture: the base images are multi-arch and the image builds and runs natively
  on `linux/amd64` as well as `linux/arm64` (Apple Silicon, no Rosetta).
- The image is self-contained: three fat JARs + `entry.sh`; all state lives in volumes.
