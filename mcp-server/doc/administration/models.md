# Models

PRJXP uses two categories of AI models:

- **Embedding models** – convert source-code chunks into fixed-size vectors for similarity search.
- **Chat models** – generate natural-language answers (and documentation) from retrieved context.

Both are configured in the Hub's `application.yml` (or `application.properties`) and can be overridden with environment variables. This chapter covers the configuration fields, supported provider types, and the stereotype mechanism for chat models.

## Embedding Models

The embedding model is responsible for turning each code chunk into a vector. PRJXP supports two configuration blocks (use one or the other depending on your deployment profile):

### `prjxp.embedding` (simple / Ollama-style)

```yaml
prjxp:
  embedding:
    type: OLLAMA            # or OPEN_AI
    apiBaseURL: http://192.168.188.92:11434
    modelName: mxbai-embed-large
    timeout: 60             # seconds
    maxSegmentsPerBatch: 32 # max texts per HTTP request
```

| Field | Type | Description |
|---|---|---|
| `type` | `OLLAMA` \| `OPEN_AI` | Provider protocol. `OLLAMA` uses the Ollama REST API; `OPEN_AI` uses the OpenAI-compatible `/v1/embeddings` endpoint. |
| `apiBaseURL` | String | Base URL of the embedding service (no trailing `/embeddings`). |
| `modelName` | String | Model identifier as known to the provider. |
| `timeout` | int | Per-request timeout in seconds. |
| `maxSegmentsPerBatch` | int | Maximum number of texts sent in a single embedding HTTP request. The per-project `tibedBatchSize` is split at this size. |

### `prjxp.embedding-model` (OpenAI-compatible)

```yaml
prjxp:
  embedding-model:
    server-type: "openai"
    provider-url: "${PRJXP_EMBEDDING_API_BASE_URL:http://localhost:1234/v1}"
    model-name: "${PRJXP_EMBEDDING_MODEL_NAME:mxbai-embed-large-v1}"
    api-key: "${EMBEDDING_API_KEY}"
    timeout-secs: 20
```

| Field | Type | Description |
|---|---|---|
| `server-type` | String | Provider identifier (e.g. `openai`). |
| `provider-url` | String | Base URL of the OpenAI-compatible API. |
| `model-name` | String | Model name as exposed by the provider. |
| `api-key` | String | Bearer token. Can be an environment-variable placeholder. |
| `timeout-secs` | int | Per-request timeout in seconds. |

### `prjxp.embeddingStoreLucene` (vector index)

```yaml
prjxp:
  embeddingStoreLucene:
    indexPath: ${LUCENE_VECTOR_DIMENSION:/app-source/.prjxp-data/lucene-index}
    vectorDimension: ${LUCENE_VECTOR_DIMENSION:1024}
```

| Field | Type | Description |
|---|---|---|
| `indexPath` | String | Filesystem path where the Lucene vector index is stored. |
| `vectorDimension` | int | Dimensionality of the embedding vectors. Must match the output dimension of the chosen embedding model (e.g. `1024` for `mxbai-embed-large`). |

## Per-project Embedding Model

The blocks above configure the **global default**. A project may declare its own embedding model in its `prjxp.yaml` marker — useful when one corpus benefits from a different model (for example a multilingual model for prose) while the rest stays on the default:

```yaml
name: mathematik
embeddingModel: text-embedding-bge-m3
embeddingDimension: 1024
embeddingQueryPrompt: ""
```

| Key | Meaning |
|---|---|
| `embeddingModel` | Model id for this project. Omitted (`null`) = inherit the global model. |
| `embeddingType` | `OPEN_AI` or `OLLAMA`. Omitted = inherit. |
| `embeddingApiBaseURL` / `embeddingApiKey` | Endpoint override. Omitted = inherit. The key is write-only in the API/UI and may be an `${ENV_VAR}` reference. |
| `embeddingDimension` | Must equal the shared Lucene dimension (`LUCENE_VECTOR_DIMENSION`). A mismatch fails the project instead of mixing vector spaces. |
| `embeddingTimeout` | Per-request timeout in seconds. Omitted = inherit. |
| `embeddingQueryPrompt` | Prefix for **queries only**. `""` means explicitly *no* prefix (bge-m3/e5); omitted = inherit the global prompt. |

A project's documents and its queries are resolved through the same profile (`ProjectEmbeddingModelResolver`), so they always share one vector space. Because all projects share one Lucene index, the **vector dimension must be identical** across models.

### Model drift guard

A successful full build or embedding import writes `index-meta-<project>.json` next to the index:

```json
{ "model": "text-embedding-bge-m3", "dimension": 1024, "chunkCount": 1646 }
```

If the project is later configured for a different model, the hub refuses to search it with:

> Project 'mathematik' was indexed with embedding model '…' but is configured for '…'. A full reindex of this project is required.

Notes:

- **Live updates do not write the meta.** They re-embed only the changed files and cannot vouch for the untouched vectors still in the index.
- **Missing meta** (legacy indexes created before this guard) only produces a `reindex recommended` log warning — it does not block search.

## Embedding Stores

Each project gets its own embedding store (a separate Lucene index). Declare them under `prjxp.embedding-stores`:

```yaml
prjxp:
  embedding-stores:
    - project-name: "prjxp"
      default: true
    - project-name: "kigbau"
```

- `project-name` – logical name of the project; the index is created under the Hub's `projects-root` directory.
- `default` – mark exactly one store as the fallback for projects that do not have an explicit store.

## Chat Models

Chat models are declared as a list under `prjxp.chatModels` (or `prjxp.chat-models` in the older YAML style). Each entry carries a **stereotype** that tells the Hub which pipeline step should use that model.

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

### Stereotypes

| Stereotype | Typical use |
|---|---|
| `default` | General Q&A / retrieval-augmented answers. |
| `detailed` | Long-form document generation (FAQ, architecture overviews). |
| `documentation` | Structured documentation output. |
| `javadoc` | Javadoc / API-comment generation. |

You may define additional stereotypes; the Hub routes each pipeline step to the matching entry. If no entry matches, the `default` stereotype is used.

### Provider (`serverType`) values observed in the source

| Value | Notes |
|---|---|
| `lm-studio` | Local LM Studio server exposing an OpenAI-compatible `/v1/chat/completions` endpoint. |
| `openai` | Any OpenAI-compatible API (also used for embeddings). |
| `ollama` | Ollama REST API (used for embeddings; also valid for chat). |

## Chat Model Configuration Fields

Each entry in the `chatModels` list maps to the `PrjXPChatModelReference` class. All fields are optional unless noted.

| Field | Type | Default | Description |
|---|---|---|---|
| `stereotype` | String | – | Pipeline-step identifier (see table above). |
| `serverType` | String | – | Provider identifier (`lm-studio`, `openai`, `ollama`, …). |
| `modelName` | String | – | Model name as known to the provider. |
| `apiKey` | String | – | Bearer token. Excluded from log output (`@ToString.Exclude`). |
| `providerUrl` | String | – | Base URL of the chat-completions endpoint. |
| `timeoutSecs` | int | `60` | Per-request timeout in seconds. |
| `temperature` | double | `0.0` | Sampling temperature. |
| `prompt` | String | – | Optional standing instructions prepended to every conversation. Supports `${ENV}` placeholders. |
| `supportsTools` | Boolean | `null` | Explicitly enables/disables native function calling. `null` (default) means auto-detect: tools are attempted and the chat falls back to the text protocol if the provider rejects them. |
| `args` | Map\<String, String\> | `{}` | Client/connection-level parameters consumed by the individual `ChatModelSupplier` implementation (e.g. Azure endpoint, `api-version`, `trust-all-certs`). |
| `bodyProperties` | Map\<String, Object\> | `{}` | Request-level properties merged into every chat-completion request body as top-level JSON fields. Use for provider-specific knobs that have no dedicated config field. Values may be booleans, numbers, strings, or nested objects; string values that look like booleans or numbers are coerced to their native JSON type by the supplier. |

### Example: disabling Qwen3 thinking mode

Qwen3's thinking mode leaks tool calls into the response content as XML, which breaks DocPipe's native function calling. Disable it via `bodyProperties`:

```yaml
bodyProperties:
  enable_thinking: false
```

## Environment Variables

The following environment variables are referenced in the source configuration. Set them in your Docker `run` / `compose` environment or in the Hub's `.env` file.

| Variable | Default | Used by |
|---|---|---|
| `PRJXP_EMBEDDING_API_BASE_URL` | `http://localhost:1234/v1` | `embedding-model.provider-url` |
| `PRJXP_EMBEDDING_MODEL_NAME` | `mxbai-embed-large-v1` | `embedding-model.model-name` |
| `EMBEDDING_API_KEY` | – | `embedding-model.api-key`, chat `apiKey` |
| `EMBEDDING_API_BASE_URL` | `http://host.docker.internal:1234/v1` | `embedding.apiBaseURL` (Docker profile) |
| `EMBEDDING_MODEL_NAME` | `mixedbread-ai/mxbai-embed-large-v1` | `embedding.modelName` (Docker profile) — global default, overridable per project |
| `PRJXP_EMBEDDING_QUERYPROMPT` | `"Represent this sentence for searching relevant passages: "` | `embedding.queryPrompt` — query-only prefix; `""` for bge-m3/e5 |
| `EMBEDDING_TIMEOUT` | `180` | `embedding.timeout` (Docker profile) |
| `PRJXP_CHAT_TIMEOUT_SECS` | `300` | `chat-models[*].timeout-secs` |
| `LUCENE_INDEX_PATH` | `/app-source/.prjxp-data/lucene-index` | `embeddingStoreLucene.indexPath` |
| `LUCENE_VECTOR_DIMENSION` | `1024` | `embeddingStoreLucene.vectorDimension` |
| `PRJXP_MAX_UPLOAD_SIZE` | `100MB` | `spring.servlet.multipart.max-file-size` / `max-request-size` |
| `SERVER_PORT` | `7007` | `server.port` |
| `PRJXP_ROOT_DIR` | `.` | Hub data directories (`import`, `projects`, `chunks`) |
| `PRJXP_HUB_URL` | `http://localhost:7007/mcp` | MCP server URL for external clients |
| `PRJXP_DOCS_DIR` | `/app/doc` | In-app documentation browser source directory |
| `MCP_CORS_ALLOWED_PATTERNS` | `http://10.*.*.*,http://172.16.*.*,http://192.168.*.*,http://localhost:*` | MCP CORS origin patterns (comma-separated, no spaces) |

> **Tip:** When deploying behind a reverse proxy with HTTPS, add your public hostname(s) to `MCP_CORS_ALLOWED_PATTERNS`. Browsers send an `Origin` header on POST/PUT/DELETE; origins not matching the patterns are rejected with HTTP 403.

_This document was generated with Doc|Pipe._

