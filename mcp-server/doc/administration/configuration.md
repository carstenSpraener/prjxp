# Configuration

PRJXP is configured through a combination of `application.yaml` files and environment variables. The same logical settings appear in two profiles: a **development** profile (run from the repository root) and a **Docker** profile (run inside the Hub container). This chapter documents every runtime setting, the environment variables that override them, and how the two profiles differ.

## Configuration Files & Resolution

All PRJXP-specific settings live under the top-level `prjxp` key in `application.yaml`. Spring Boot binds them to the `PrjXPConfig` class via `@ConfigurationProperties(prefix = "prjxp")`.

| Profile | Working directory | Typical file |
|---------|------------------|--------------|
| Development | repository root | `application.yaml` (dev) |
| Docker Hub | `/app` inside the container | `application.yaml` (Docker) |

Key differences between the two profiles:

- **Embedding type** – dev uses `OLLAMA`; Docker uses `OPEN_AI` (any OpenAI-compatible endpoint such as LM Studio).
- **Upload limits** – dev defaults to `100 MB` (overridable via `PRJXP_MAX_UPLOAD_SIZE`); Docker hard-codes `2 GB` to match the Hub's import limit.
- **Docs directory** – dev points to `mcp-server/doc` (relative to the repo root); Docker points to `/app/doc` (baked into the image, overridable via a bind mount).
- **Network addresses** – dev uses `localhost` / LAN IPs; Docker uses `host.docker.internal` to reach services on the host.
- **Bean overriding** – the Docker profile sets `spring.main.allow-bean-definition-overriding: true` and excludes `**/package-info.java` from devtools restart.

Both profiles share the same `server.port` (default `7007`) and the MCP server protocol (`STREAMABLE`).

### Project files (`prjxp.yaml`)

Level 2 of the configuration layering is the **per-project** `prjxp.yaml` (or `prjxp.yml`) marker
file next to the sources — in the hub, its presence also registers a live project. All keys are
flat; omitted keys keep the default shown here (or, for the embedding profile, inherit level 1).
The parser/writer is `ProjectConfigFileParser`, so every key below survives a UI save round-trip.

| Key | Default | Meaning |
|-----|---------|---------|
| `name` | directory name | Project name — the value stamped on every chunk (`pxchunk_project`). |
| `rootDir` | `.` | Project root; all globs and exclusions are relative to it. |
| `jsonlFile` | `px-chunks.jsonl` | Chunk output file (hub-managed for live projects). |
| `graphFile` | derived | Code-graph artifact; defaults next to the JSONL (`*.graph.json`). |
| `chunoWhiteList` | union of the loaded packs' extensions | Comma-separated file extensions that may be chunked. |
| `excludeDirNames` | vendor/VCS/build/IDE names (incl. `target`, `build`) | Directory *names* never indexed (any path segment, case-insensitive). |
| `sourceDirNames` | `src` | Directory names that mark a source tree; inside them `excludeDirNames` no longer applies. |
| `excludePaths` | empty | Project-relative path globs never indexed; applies everywhere and wins over `sourcePaths`. |
| `sourcePaths` | empty | Project-relative path globs that stay source even below `target`/`build` (e.g. `target/generated-sources/**`). |
| `tibedBatchSize` | `32` | Chunks per embedding batch. |
| `tibedResetStore` | `false` | Clear the project's documents before re-embedding. |
| `fulltext` | `false` | Write a lossless full-text copy of every file for `readFile`. |
| `liveUpdate` | `true` | Per-project opt-out for the hub's live updates. |
| `prompt` | — | Standing instructions prepended to chat conversations (`${ENV}` placeholders allowed). |
| `embeddingsFile` | — | Pre-computed embeddings (JSONL) to import instead of chunking. |
| `embedDependencies` / `dependencyDepth` / `dependencyWhitelist` | `false` / `2` / empty | Embed resolved build dependencies as library projects. |
| `mavenDependency`, `gitUrl`, `gitToken` | — | Origin markers written by the hub for library/GitHub-imported projects. |
| `embeddingModel`, `embeddingType`, `embeddingApiBaseURL`, `embeddingApiKey`, `embeddingDimension`, `embeddingTimeout`, `embeddingQueryPrompt` | `null` = inherit | Per-project embedding profile (see [Per-project overrides](#per-project-overrides)); `embeddingQueryPrompt: ""` means explicitly no prefix. |

**Path globs** (`excludePaths`, `sourcePaths`) use `**` (crosses directories), `*` (one segment)
and `?` (one character), are anchored at `rootDir` — so a submodule needs `**/target/...` — and
follow the file system's case handling: case-insensitive on Windows, case-sensitive on Linux/macOS.
A ready-to-copy example is in
[mcp-server/README.md → Project Configuration](../../README.md#project-configuration-prjxpyaml).

## Environment Variables

Every environment variable referenced in the configuration, with its default and the property it overrides:

| Variable | Default | Property overridden | Profile |
|----------|---------|---------------------|---------|
| `SERVER_PORT` | `7007` | `server.port` | both |
| `PRJXP_ROOT_DIR` | `.` | `prjxp.hub.import-dir`, `prjxp.hub.projects-root`, `prjxp.hub.live-jsonl-dir` | dev |
| `PRJXP_MAX_UPLOAD_SIZE` | `100MB` | `spring.servlet.multipart.max-file-size` / `max-request-size` | dev |
| `PRJXP_EMBEDDING_API_BASE_URL` | `http://localhost:1234/v1` | `prjxp.embedding-model.provider-url` | dev |
| `PRJXP_EMBEDDING_MODEL_NAME` | `mxbai-embed-large-v1` | `prjxp.embedding-model.model-name` | dev |
| `EMBEDDING_API_KEY` | *(no default in dev; `dummy` in Docker)* | `prjxp.embedding-model.api-key` / `prjxp.embedding.apiKey` | both |
| `PRJXP_CHAT_TIMEOUT_SECS` | `300` | `prjxp.chat-models[0].timeout-secs` | dev |
| `LUCENE_INDEX_PATH` | `/app-source/.prjxp-data/lucene-index` | `prjxp.embeddingStoreLucene.indexPath` | Docker |
| `LUCENE_VECTOR_DIMENSION` | `1024` | `prjxp.embeddingStoreLucene.vectorDimension` | Docker |
| `EMBEDDING_API_BASE_URL` | `http://host.docker.internal:1234/v1` | `prjxp.embedding.apiBaseURL` | Docker |
| `EMBEDDING_MODEL_NAME` | `mixedbread-ai/mxbai-embed-large-v1` | `prjxp.embedding.modelName` | Docker |
| `PRJXP_EMBEDDING_QUERYPROMPT` | `"Represent this sentence for searching relevant passages: "` | `prjxp.embedding.queryPrompt` | Docker |
| `EMBEDDING_TIMEOUT` | `180` | `prjxp.embedding.timeout` | Docker |
| `PRJXP_DOCS_DIR` | `/app/doc` | `prjxp.docs.dir` | Docker |
| `MCP_CORS_ALLOWED_PATTERNS` | `http://10.*.*.*,http://172.16.*.*,http://192.168.*.*,http://localhost:*` | `mcp.cors.allowed-patterns` | Docker |
| `PRJXP_HUB_URL` | `http://localhost:7007/mcp` | `prjxp.mcp-servers[0].url` | Docker |
| `PRJXP_TRANSFER_PASSWORD` | *(used as env-var name for transfer password)* | `prjxp.transfer.passwordEnv` | both |

> **CORS note:** The `allowed-patterns` value is a comma-separated list with **no spaces after commas**. Browsers send an `Origin` header on `POST`/`PUT`/`DELETE`; origins that do not match any pattern are rejected with HTTP 403. When deploying behind a reverse proxy with HTTPS, add your public hostname(s) to this list.

## Hub & Storage Paths

The Hub exposes a web UI and REST endpoints for importing projects, browsing chunks, and managing embedding stores. Its filesystem layout is controlled by three properties (dev profile):

```yaml
prjxp:
  hub:
    enabled: true
    import-dir: ${PRJXP_ROOT_DIR:.}/.prjxp-data/import
    projects-root: ${PRJXP_ROOT_DIR:.}/.prjxp-data/projects
    live-jsonl-dir: ${PRJXP_ROOT_DIR:.}/.prjxp-data/chunks
```

| Property | Purpose |
|----------|---------|
| `import-dir` | Staging area for uploaded archives / JSONL files before ingestion. |
| `projects-root` | Root directory under which each project's data (index, metadata) is stored. |
| `live-jsonl-dir` | Directory for the live chunk JSONL files produced during ingestion. |

In Docker, the equivalent Lucene index path is:

```yaml
prjxp:
  embeddingStoreLucene:
    indexPath: ${LUCENE_INDEX_PATH:/app-source/.prjxp-data/lucene-index}
    vectorDimension: ${LUCENE_VECTOR_DIMENSION:1024}
    name: "prjxp"
```

The `vectorDimension` must match the output dimension of the configured embedding model. The default `1024` corresponds to `mxbai-embed-large`.

### Embedding Stores

The `prjxp.embedding-stores` list declares which projects have a dedicated embedding store and which one is the default:

```yaml
prjxp:
  embedding-stores:
    - project-name: "prjxp"
      default: true
    - project-name: "kigbau"
```

### MCP Server References

External MCP servers that the Hub can call (Docker profile):

```yaml
prjxp:
  mcp-servers:
    - name: prjxp
      type: http
      url: ${PRJXP_HUB_URL:http://localhost:7007/mcp}
```

### Docs Browser

```yaml
# dev
prjxp:
  docs:
    dir: mcp-server/doc

# Docker
prjxp:
  docs:
    dir: ${PRJXP_DOCS_DIR:/app/doc}
```

The directory is read at runtime by the in-app documentation browser. In Docker the path is baked into the image; override it with a bind mount on `/app/doc`.

## Embedding Model

PRJXP supports two embedding back-ends, selected by the `type` field:

| `type` value | Provider | Typical use |
|--------------|----------|-------------|
| `OLLAMA` | Ollama HTTP API | Local GPU inference (dev) |
| `OPEN_AI` | Any OpenAI-compatible `/v1/embeddings` endpoint | LM Studio, vLLM, hosted APIs (Docker) |

### Development profile (Ollama)

```yaml
prjxp:
  embedding:
    type: OLLAMA
    apiBaseURL: http://192.168.188.92:11434
    modelName: mxbai-embed-large
    timeout: 60
    maxSegmentsPerBatch: 32
```

### Docker profile (OpenAI-compatible)

```yaml
prjxp:
  embedding:
    type: "OPEN_AI"
    apiBaseURL: ${EMBEDDING_API_BASE_URL:http://host.docker.internal:1234/v1}
    modelName: ${EMBEDDING_MODEL_NAME:mixedbread-ai/mxbai-embed-large-v1}
    timeout: ${EMBEDDING_TIMEOUT:180}
    apiKey: ${EMBEDDING_API_KEY:dummy}
    maxSegmentsPerBatch: 250
```

### All `EmbeddingConfig` properties

| Property | Type | Default | Description |
|----------|------|---------|-------------|
| `type` | `OLLAMA` \| `OPEN_AI` | `OPEN_AI` | Back-end selector. |
| `apiBaseURL` | String | `http://host.docker.internal:1234` | Base URL of the embedding service. |
| `apiKey` | String | `lm-studio` | API key (excluded from `toString`). |
| `modelName` | String | `mxbai-embed-large-v1` | **Default** model identifier sent to the provider. A project may override it in its `prjxp.yaml` (see [Per-project Embedding Model](models.md#per-project-embedding-model)). |
| `dimensions` | Integer | *(null)* | Optional output vector dimension (e.g. for `text-embedding-3-large`). |
| `trustAllCerts` | boolean | `false` | Disables TLS certificate validation for self-signed local endpoints. |
| `timeout` | int (seconds) | `20` | HTTP timeout per embedding request. |
| `customHeaders` | Map | *(empty)* | Extra HTTP headers appended to every request. |
| `customQueryParams` | Map | *(empty)* | Extra query parameters appended to every request. |
| `maxSegmentsPerBatch` | int | `32` | Maximum texts per single HTTP request. The per-project `tibedBatchSize` is split at this size. |
| `queryPrompt` | String | `"Represent this sentence for searching relevant passages: "` | Prefix prepended to retrieval queries. Set to `""` for models that need no prompt (bge-m3, e5, …). |

> **Why `maxSegmentsPerBatch` matters:** langchain4j's `OpenAiEmbeddingModel` defaults this to 2048, which makes a large `embedAll()` a single giant request that a local model (LM Studio / Ollama) times out on. Capping it keeps every request small enough to complete within `timeout`.

### User-configurable embedding model (Globals panel)

A separate, simpler reference for the web UI's "Globals" panel:

```yaml
prjxp:
  embedding-model:
    server-type: "openai"
    provider-url: "${PRJXP_EMBEDDING_API_BASE_URL:http://localhost:1234/v1}"
    model-name: "${PRJXP_EMBEDDING_MODEL_NAME:mxbai-embed-large-v1}"
    api-key: "${EMBEDDING_API_KEY}"
    timeout-secs: 20
```

### Per-project overrides

Everything above is the **global default**. A project's `prjxp.yaml` may override the embedding profile with flat keys:

```yaml
name: mathematik
embeddingModel: text-embedding-bge-m3
embeddingDimension: 1024
embeddingQueryPrompt: ""
```

Precedence, per project: `prjxp.yaml` value → global `prjxp.embedding.*` → `EMBEDDING_*` environment variable → built-in default. `null`/omitted means "inherit"; an empty `embeddingQueryPrompt: ""` is an explicit *no prefix* and is preserved through parser, writer and REST. The same profile is used for ingestion and for queries.

A model change requires a full reindex of that project: the hub compares the configured model with `index-meta-<project>.json` and blocks the search on a mismatch (see [models.md](models.md#model-drift-guard)). Because the index is shared, `embeddingDimension` must equal `LUCENE_VECTOR_DIMENSION` for every project.

## Chat Models

Chat models are declared as a list. Each entry carries a **stereotype** (or `stereo-type` in the dev profile) that the DocPipe and other features use to select the appropriate model.

### Development profile

```yaml
prjxp:
  chat-models:
    - stereo-type: "default"
      server-type: "lm-studio"
      model-name: "qwen3.8-27B"
      api-key: "lm-studio"
      provider-url: "http://localhost:1234/v1"
      timeout-secs: ${PRJXP_CHAT_TIMEOUT_SECS:300}
```

The 300-second default accounts for a local 27 B model generating long documents (FAQ, architecture, …). Override with `PRJXP_CHAT_TIMEOUT_SECS` if your hardware is faster or slower.

### Docker profile

```yaml
prjxp:
  chatModels:
    - stereotype: detailed
      serverType: lm-studio
      providerUrl: http://host.docker.internal:1234/v1
      modelName: qwen3.8-27b-splash
      timeoutSecs: 600
      apiKey: ${EMBEDDING_API_KEY}
      bodyProperties:
        enable_thinking: false

    - stereotype: documentation
      serverType: lm-studio
      providerUrl: http://host.docker.internal:1234/v1
      modelName: qwen3.8-27b-splash
      timeoutSecs: 600
      apiKey: ${EMBEDDING_API_KEY}
      bodyProperties:
        enable_thinking: false

    - stereotype: javadoc
      serverType: lm-studio
      providerUrl: http://host.docker.internal:1234/v1
      modelName: qwen3.8-27b-splash
      timeoutSecs: 600
      apiKey: ${EMBEDDING_API_KEY}
      bodyProperties:
        enable_thinking: false
```

> **`enable_thinking: false`** – Qwen 3's "thinking" mode breaks native tool-calling (the function call leaks into the response content as XML). DocPipe relies on native function calling, so thinking is disabled for every stereotype.

### Chat model properties

| Property | Description |
|----------|-------------|
| `stereotype` / `stereo-type` | Logical role: `default`, `detailed`, `documentation`, `javadoc`, … |
| `serverType` / `server-type` | Provider type (e.g. `lm-studio`). |
| `providerUrl` / `provider-url` | Base URL of the chat-completions endpoint. |
| `modelName` / `model-name` | Model identifier. |
| `apiKey` | API key (may reference an env var). |
| `timeoutSecs` / `timeout-secs` | Per-request timeout in seconds. |
| `bodyProperties` | Arbitrary key-value pairs merged into the JSON request body. |

## Server, Network & Upload Limits

```yaml
server:
  port: ${SERVER_PORT:7007}
  forward-headers-strategy: framework
  tomcat:
    connection-linger: -1        # dev only

mcp:
  cors:
    allowed-patterns: ${MCP_CORS_ALLOWED_PATTERNS:http://10.*.*.*,http://172.16.*.*,http://192.168.*.*,http://localhost:*}

spring:
  servlet:
    multipart:
      max-file-size: 2GB         # Docker (dev: ${PRJXP_MAX_UPLOAD_SIZE:100MB})
      max-request-size: 2GB      # Docker (dev: ${PRJXP_MAX_UPLOAD_SIZE:100MB})
  main:
    allow-bean-definition-overriding: true   # Docker only
  devtools:
    restart:
      additional-exclude: "**/package-info.java"  # Docker only
  ai:
    mcp:
      server:
        protocol: STREAMABLE
        name: "prjxp-mcp"        # dev only
        version: "1.0.0"         # dev only
```

| Setting | Purpose |
|---------|---------|
| `server.port` | TCP port for the Hub web UI and REST API. Default `7007`. |
| `forward-headers-strategy: framework` | Trusts `X-Forwarded-*` headers from a reverse proxy. |
| `tomcat.connection-linger: -1` | Disables Tomcat's connection-linger timeout (dev; avoids idle-connection issues with long-running MCP sessions). |
| `mcp.cors.allowed-patterns` | Comma-separated origin patterns. Non-matching origins receive HTTP 403 on `POST`/`PUT`/`DELETE`. |
| `spring.servlet.multipart.*` | Must be ≥ the Hub's import limit. Spring's default is 1 MB per file and would reject project archives. |
| `spring.ai.mcp.server.protocol` | `STREAMABLE` – the MCP transport used by the built-in MCP server. |

## Semantic Graph, Signatures & Reranking

### Semantic Graph

```yaml
prjxp:
  semanticGraph:
    enabled: true
    calibrate: false
    gamma: 1.0
    threshold: 0.85
    k: 20
    requireMutual: true
    parallelism: 0
    maxNodes: 0
```

| Property | Default | Description |
|----------|---------|-------------|
| `enabled` | `true` | Toggle the semantic-graph enrichment phase. |
| `calibrate` | `false` | Run calibration (used during Phase-05 E2E tuning). |
| `gamma` | `1.0` | Exponent applied to similarity scores. |
| `threshold` | `0.85` | Minimum cosine similarity for an edge to be created. |
| `k` | `20` | Number of nearest neighbours per chunk. |
| `requireMutual` | `true` | Edge is kept only if both chunks rank each other in their top-k. |
| `parallelism` | `0` | Thread pool size for the per-chunk kNN search. `0` = available processors. The search is read-only and Lucene's `SearcherManager` is thread-safe, so the speedup is near-linear. |
| `maxNodes` | `0` | Runtime guard. Above this many graph nodes (class frames, norms, prose chunks — not project chunks) the phase is skipped with a single warning and the index stays complete and searchable (only clusters/graph metadata are missing). Memory itself is bounded by the streaming pipeline, so the guard only exists for runs whose wall time would be unreasonable. `0` disables it. |

### Signatures (Null-LLM keyword layer)

```yaml
prjxp:
  signature:
    enabled: true
    topN: 8
    minTermLength: 3
    maxChunks: 0
```

Writes TF-IDF keywords per chunk and c-TF-IDF keywords per cluster as chunk metadata after embedding. No LLM call is required.

| Property | Default | Description |
|----------|---------|-------------|
| `maxChunks` | `0` | Runtime guard for the signature pass. Above this many indexed chunks the layer is skipped with a single warning; the index itself is unaffected. `0` disables the guard. |

### Graph Reranking

```yaml
prjxp:
  graph:
    rerank:
      floor: 0.98
      b-graph: 5.0
      cap: 5.0
      w-base: 1.0
```

| Property | Value | Description |
|----------|-------|-------------|
| `floor` | `0.98` | Minimum multiplicative weight. Weights are degree-centrality values normalised by the max degree of the whole edge set (external hub types like `java.util.List` dominate it, so the observed range is 0 – 0.145, p99 ≈ 0.026). With `floor = 0.8` nearly every code chunk is demoted by ~20 % and semantically weaker doc chunks win even for code-specific queries. `0.98` keeps code on top while still damping peripheral nodes (measured: mean rank shift ≈ 7 positions). |
| `b-graph` | `5.0` | Graph-similarity boost factor. |
| `cap` | `5.0` | Maximum multiplicative weight. |
| `w-base` | `1.0` | Base weight before graph adjustment. |

### Reader Limits (MCP `readFile` tool)

| Property | Default | Description |
|----------|---------|-------------|
| `prjxp.reader-max-output-chars` | `100 000` | Maximum characters returned by the `readFile` MCP tool (`0` = uncapped). |
| `prjxp.reader-max-lines` | `100` | Default line window when no `limit` is given (`full=true` bypasses it). |
| `prjxp.reader-full-max-lines` | `200` | Hard line cap for `readFile` with `full=true`. Larger files must be paged with `offset`/`limit` or read symbol-by-symbol with `readBySignature`. |

### Transfer (External Embedding)

```yaml
prjxp:
  transfer:
    passwordEnv: "PRJXP_TRANSFER_PASSWORD"
    encrypt: AUTO
    input: null
    output: null
    mode: STORE
```

| Property | Default | Description |
|----------|---------|-------------|
| `passwordEnv` | `PRJXP_TRANSFER_PASSWORD` | Name of the environment variable holding the transfer password. |
| `encrypt` | `AUTO` | `AUTO`, `ON`, or `OFF` – controls whether the transfer payload is encrypted. |
| `input` | *(null)* | Input file path for the transfer. |
| `output` | *(null)* | Output file path for the transfer. |
| `mode` | `STORE` | `STORE` or `EXPORT` – whether to write to the local store or export for external processing. |

### Enrich-Only Flag

```yaml
prjxp:
  enrichOnly: false
```

When `true`, the tibed pipeline skips ingestion (JSONL read + embedding) and runs only the enrichment phase (semantic graph + signatures) against the existing index. Set by the `--enrich-only` CLI flag; never `true` in the Hub (the in-process pipeline always ingests).

_This document was generated with Doc|Pipe._

