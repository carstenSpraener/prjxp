# prjxp mcp-server

A Spring Boot application that exposes a **Model Context Protocol (MCP)** server and a **REST API** for searching, reading, and navigating indexed code projects. It provides LLM agents and web clients with structured access to project source code, documentation, code graphs, and semantic embeddings.

## Architecture Overview

```
┌─────────────────────────────────────────────────────────────────────┐
│                        mcp-server (Spring Boot)                     │
├─────────────────────────────────────────────────────────────────────┤
│                                                                     │
│  ┌──────────────┐  ┌──────────────┐  ┌───────────────────────────┐ │
│  │   MCP Layer  │  │   REST API   │  │       Hub (optional)      │ │
│  │  (JSON-RPC)  │  │  (OpenAPI)   │  │  prjxp.hub.enabled=true   │ │
│  └──────┬───────┘  └──────┬───────┘  └─────────────┬─────────────┘ │
│         │                  │                        │               │
│  ┌──────▼──────────────────▼────────────────────────▼─────────────┐ │
│  │                    PrjxpToolService                             │ │
│  │  (shared logic: search, read, graph, config, chunks)           │ │
│  └──────┬──────────────────────────────────────────────────────────┘ │
│         │                                                           │
│  ┌──────▼──────────────────────────────────────────────────────────┐ │
│  │              Search / Graph / Reader Services                   │ │
│  │  GrepSearchService · VectorSearchService · FileGraphService     │ │
│  │  ReaderService · SymbolReaderService · SemanticGraphService     │ │
│  │  GraphSearchService · ConfigCatalogService · FileListService    │ │
│  └──────┬──────────────────────────────────────────────────────────┘ │
│         │                                                           │
│  ┌──────▼──────────────────────────────────────────────────────────┐ │
│  │         Lucene Embedding Store  +  PxChunkDao (per project)     │ │
│  └─────────────────────────────────────────────────────────────────┘ │
└─────────────────────────────────────────────────────────────────────┘
```

## Two Operating Modes

| Mode | Trigger | Web Server | Use Case |
|------|---------|-----------|----------|
| **CLI** (default) | `prjxp.hub.enabled` is `false` or unset | **None** (`spring.main.web-application-type=none`) | Bundled CLI runners execute and exit |
| **Hub** | `prjxp.hub.enabled=true` | Embedded (Tomcat) | Multi-project server with MCP, REST, chat, and project lifecycle |

The `CliModeEnvironmentPostProcessor` automatically sets `spring.main.web-application-type=none` in CLI mode so no web server starts. An explicit user setting always wins.

## Quick Start

### Prerequisites

- Java 21+
- A running embedding model (Ollama, OpenAI-compatible, or LM Studio)
- A chat model (for the hub chat feature)
- `git` on PATH (for GitHub import, hub mode)

### Configuration

Create `application.yaml` (or use environment variables):

```yaml
prjxp:
  hub:
    enabled: true                    # Enable hub mode (web server, MCP, project lifecycle)
    import-dir: /import              # Directory watched for tar/embedded uploads
    projects-root: /projects         # Root for extracted snapshot projects
    live-jsonl-dir: /data/chunks     # Hub-managed JSONL for live projects
    libraries-root: /libraries       # Root for materialized library projects
    github-root: /github             # Root for cloned GitHub projects
    poll-interval-ms: 5000
    live-update-enabled: true
    live-update-base-interval-ms: 300000
    live-update-max-interval-ms: 3600000

  embedding:
    type: OLLAMA                     # OLLAMA | OPEN_AI
    api-base-url: http://localhost:11434
    model-name: nomic-embed-text
    dimensions: 768
    timeout: 60
    max-segments-per-batch: 32

  embedding-store-lucene:
    index-path: /data/lucene-index
    vector-dimension: 768

  chat-models:
    - stereo-type: default
      server-type: ollama
      model-name: llama3
      provider-url: http://localhost:11434
      timeout-secs: 120
      temperature: 0.7

  reader-max-lines: 100
  reader-full-max-lines: 200
  reader-max-output-chars: 10000

mcp:
  cors:
    allowed-patterns: "http://localhost:*"
```

### Environment Variables (Secrets)

```bash
# Embedding API key (for OPEN_AI type)
export PRJXP_EMBEDDING_API_KEY_XXXX=sk-...

# Chat API key
export PRJXP_CHAT_API_KEY_XXXX=sk-...

# GitHub token encryption key (hub mode)
export PRJXP_HUB_GITHUB_TOKEN_KEY=your-encryption-passphrase

# Default GitHub PAT (hub mode) — the setup wizard writes it to .env;
# application.yaml only keeps the ${PRJXP_HUB_GITHUB_PAT} reference.
export PRJXP_HUB_GITHUB_PAT=ghp_...
```

### Run

```bash
java -jar mcp-server.jar
```

In hub mode the server listens on port **8080** by default.

---

## MCP Tools

When `prjxp.hub.enabled=true`, the server exposes **16 MCP tools** via the `/mcp` endpoint (JSON-RPC 2.0). Every tool requires an explicit `project` parameter (no implicit default). Call `listProjects` first to discover valid names.

### Discovery

| Tool | Description | Key Parameters |
|------|-------------|----------------|
| `listProjects` | Lists searchable projects with last index update | *(none)* |
| `listFiles` | List files by prefix or glob (`*` spans `/`) | `path`, `project`, `limit` (default 50, max 500) |
| `listConfig` | Configured properties (name, type, default, source) | `project`, `tokenBudget` |

### Search

| Tool | Description | Key Parameters |
|------|-------------|----------------|
| `vectorSearch` | Semantic vector search; returns up to 10 files with chunk_id, score, snippet | `userQuestion`, `project`, `similarity` (default 0.95), `maxResults` (default 10, max 20), `sourceType` (code/docs/all), `includeTests`, `tokenBudget` |
| `grep` | Exact full-text search; returns `file:line` hits ranked by hit count | `query`, `project`, `mode` (substring/exact/regex), `language`, `limit` (default 20, max 100), `includeTests`, `contentLevel` (names/lines) |

### Reading

| Tool | Description | Key Parameters |
|------|-------------|----------------|
| `readFile` | Read a file range (lenient path resolution) | `file`, `project`, `offset`, `limit` (default 100), `full` (≤200 lines) |
| `readBySignature` | Read one symbol: `FQN#name` or class FQN (returns javadoc + body) | `method`, `project`, `container`, `includeBodies`, `maxBodies` (default 3, max 10) |
| `readChunks` | Full content of chunks by ID from vectorSearch | `project`, `ids` (comma-separated, max 10; prefer 1–3) |

### Code Graph (Typed)

| Tool | Description | Key Parameters |
|------|-------------|----------------|
| `graphFile` | Typed neighbours of a file (imports, inheritance, calls) | `file`, `project`, `maxEdges` (default 30, max 500), `includeExternal`, `offset`, `contentLevel` (FULL/AGGREGATED), `tokenBudget` |
| `graphNode` | Typed neighbours of a class/method id (CALL, CONTAINS, FIELD, …) | `symbol`, `project`, `maxEdges`, `includeExternal`, `offset`, `contentLevel`, `tokenBudget` |
| `graphSearch` | Bounded subgraph for "what is X wired to" (BFS/DFS) | `question`, `project`, `mode` (bfs/dfs), `depth` (1–6, default 3), `tokenBudget`, `contextFilter`, `maxSeeds` (1–5) |
| `graphCluster` | Important typed-code cluster members ranked by degree | `clusterId`, `project`, `topN` (default 10, max 50) |
| `graphClusterOverview` | Largest typed-code clusters with sizes and top members | `project`, `topN` (default 10, max 50) |

### Semantic Graph (Embedding-based)

| Tool | Description | Key Parameters |
|------|-------------|----------------|
| `semanticGraphCluster` | Semantic cluster members across docs and class frames | `clusterId` (sN), `project`, `topN` |
| `semanticGraphNode` | Project-scoped semantic neighbours with files and scores | `nodeId`, `project`, `maxEdges` (default 20, max 100) |
| `semanticGraphOverview` | Largest semantic clusters with member counts and calibration warning | `project`, `topN` |

### Recommended Search Strategy

```
1. vectorSearch  →  broad semantic overview (concept discovery)
2. grep          →  exact text / identifiers / call sites
3. readFile / readBySignature  →  actual source code
```

Orthogonal to the ladder: `listFiles` for structural discovery by path pattern.

---

## REST API

All endpoints are under `/api/` and active in hub mode. OpenAPI docs at `/v3/api-docs`.

### Tools (`/api/tools`)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/tools/ping` | GET | Health check (returns `"pong!"`) |
| `/api/tools/context` | GET | Semantic context (legacy enrichment) |
| `/api/tools/vectorSearch` | GET | Vector search (`query`, `project`, `language`, `limit`) |
| `/api/tools/grep` | GET | Full-text search (`query`, `project`, `language`, `limit`, `contentLevel`) |
| `/api/tools/byIndex` | GET | Deterministic symbol search (`language`, `fqn`/`methodName`/`signatureHash`/`containerFqn`, `project`, `limit`) |
| `/api/tools/files` | GET | List files (`path`, `project`, `limit`) |
| `/api/tools/projects` | GET | All projects with lifecycle status |
| `/api/tools/meta-search-params` | GET | Machine-readable search parameter schema |

### Projects (`/api/projects`)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/projects` | GET | List all projects with stats and config |
| `/api/projects` | POST | Create a new project |
| `/api/projects/{name}` | PUT | Update project configuration |
| `/api/projects/{name}` | DELETE | Delete project (scoped index wipe + dir removal for SNAPSHOT) |
| `/api/projects/{name}/reindex` | POST | Full pipeline re-run (async, 202) |
| `/api/projects/{name}/docpipe` | POST | DocPipe-only re-run (docs only, code index untouched) |
| `/api/projects/{name}/embed-dependencies` | POST | Trigger dependency materialization |
| `/api/projects/{name}/reimport` | POST | Re-materialize a library project |
| `/api/projects/{name}/reindex-status` | GET | Current reindex status and progress (0–100) |
| `/api/projects/{name}/stats` | GET | Detailed statistics (chunk count, file count, languages) |
| `/api/projects/{name}/importEmbeddings` | POST | Upload pre-embedded JSONL (multipart) |
| `/api/projects/import-github` | POST | Import a GitHub repo by URL (async, 202) |
| `/api/projects/{name}/update-github` | POST | Update a GitHub project (git pull + re-embed, async) |
| `/api/projects/github-operations` | GET | Recent async GitHub operations |
| `/api/projects/upload-archive` | POST | Upload a TAR/ZIP for import |
| `/api/projects/upload-embedded` | POST | Upload a pre-embedded archive (JSONL/GZ/TGZ/ZIP) |
| `/api/projects/live-scan` | GET | Scan import dir for live project candidates |

### Chat (`/api/chat`)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/chat/send` | POST | Send a message (JSON response) |
| `/api/chat/send` | POST (SSE) | Send a message with SSE streaming (phase feedback) |
| `/api/chat/projects` | POST | List available projects for RAG |
| `/api/chat/tools` | POST | List available tools |

Chat request body:

```json
{
  "message": "How does the chunking pipeline work?",
  "chatModelName": "default",
  "projectContext": "my-project",
  "useTools": true,
  "messages": [
    { "role": "user", "content": "..." },
    { "role": "assistant", "content": "..." }
  ]
}
```

### System (`/api/system`)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/system/health` | GET | CPU, memory, disk, active connections |
| `/api/system/query-stats` | GET | Query stats (total, avg/p95 latency, cache hits/misses, recent queries) |

### Setup (`/api/setup`)

Guided setup wizard for embedding, chat, GitHub, and optimization configuration.

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/setup/status` | GET | Current setup status (per-step: configured, tested, skipped) |
| `/api/setup/configuration` | GET | Full configuration (secrets masked) |
| `/api/setup/test-embedding` | POST | Test embedding model connectivity |
| `/api/setup/test-chat` | POST | Test chat model connectivity |
| `/api/setup/test-github` | POST | Test GitHub token |
| `/api/setup/save` | POST | Save a step (embedding/chat/github/optimization) |
| `/api/setup/complete` | POST | Mark setup complete |

### Globals (`/api/globals`)

CRUD for embedding and chat model configuration with optimistic concurrency (`If-Match` / `ETag`).

### Documentation (`/api/docs`)

| Endpoint | Method | Description |
|----------|--------|-------------|
| `/api/docs/tree` | GET | Documentation tree (folders, markdown docs, H2 chapters) |
| `/api/docs/content` | GET | Raw markdown of a document (`?path=...`) |
| `/api/docs/file` | GET | Static asset (images, etc.) |

### MCP Protocol (`/mcp`)

Standard MCP JSON-RPC endpoint. The `McpCompatibilityFilter` handles legacy protocol version negotiation (`server/discover`) and strips unsupported capability flags from `initialize` requests.

---

## Project Lifecycle

### Project Kinds

| Kind | Source | Ownership | Vanish Policy |
|------|--------|-----------|---------------|
| **SNAPSHOT** | Tar import, embedded archive, library, GitHub clone | Hub-managed | Unregister only (no index wipe) |
| **LIVE** | Marker file (`prjxp.yaml`) in import dir | User-owned | Unregister + index wipe |

### Pipeline Phases

```
IMPORTING → CHUNKING → EMBEDDING → READY
                (10%)     (80%)    (100%)
```

- **Keep-old-index semantics**: The old index stays in use (project remains searchable) until the final swap. Only the swap (scoped `removeAll` + batched import) is briefly offline.
- **Failure**: If the old index is intact (failure before swap), the project stays `READY` with the old index. Otherwise `FAILED`.
- **Live updates**: Adaptive polling (5 min base → 60 min cap). Changed files are re-embedded incrementally; the old index is never fully rebuilt.

### Import Flows

1. **Tar upload**: Drop a `.tar`/`.tgz`/`.tar.gz` into the import dir → extracted → pipeline
2. **Embedded archive**: Drop `<Name>-embedded.(jsonl|gz|tgz|zip)` → compatibility check → swap
3. **GitHub**: `POST /api/projects/import-github` with `{"url": "..."}` → shallow clone → pipeline
4. **Live**: Place a `prjxp.yaml` marker in the import dir → discovered on next poll → pipeline

---

## Configuration Reference

### Core

| Property | Default | Description |
|----------|---------|-------------|
| `prjxp.hub.enabled` | `false` | Master switch for hub mode |
| `prjxp.embedding.type` | – | `OLLAMA` or `OPEN_AI` |
| `prjxp.embedding.api-base-url` | – | Provider URL |
| `prjxp.embedding.model-name` | – | Model name |
| `prjxp.embedding.dimensions` | – | Vector dimension |
| `prjxp.embedding-store-lucene.index-path` | – | Lucene index directory |
| `prjxp.embedding-store-lucene.vector-dimension` | – | Must match embedding model |
| `prjxp.reader-max-lines` | `100` | Default lines for `readFile` |
| `prjxp.reader-full-max-lines` | `200` | Cap for `readFile(full=true)` |
| `prjxp.reader-max-output-chars` | `10000` | Character cap for reader output |

### Hub

| Property | Default | Description |
|----------|---------|-------------|
| `prjxp.hub.import-dir` | `/import` | Watched for uploads |
| `prjxp.hub.projects-root` | `/projects` | Snapshot project root |
| `prjxp.hub.live-jsonl-dir` | `/data/chunks` | Live project JSONL |
| `prjxp.hub.libraries-root` | `/libraries` | Library project root |
| `prjxp.hub.github-root` | `/github` | GitHub clone root |
| `prjxp.hub.poll-interval-ms` | `5000` | Import poller interval |
| `prjxp.hub.live-update-enabled` | `true` | Master switch for live updates |
| `prjxp.hub.live-update-base-interval-ms` | `300000` | Base poll interval (5 min) |
| `prjxp.hub.live-update-max-interval-ms` | `3600000` | Max poll interval (60 min) |
| `prjxp.hub.stats-refresh-interval-ms` | `60000` | Periodic stats cache refresh |
| `prjxp.hub.max-tar-bytes` | `2 GiB` | Max tar file size |
| `prjxp.hub.max-extracted-bytes` | `4 GiB` | Compression-bomb guard |
| `prjxp.hub.max-entries` | `100000` | Max tar entries |
| `prjxp.hub.scan-exclude-dir-names` | `.git,.svn,.hg,node_modules` | Dirs the marker scan skips |
| `prjxp.hub.scan-max-depth` | `8` | Max recursion depth for marker scan |
| `prjxp.hub.compatibility-sample-size` | `4` | Vectors sampled for compatibility check |
| `prjxp.hub.compatibility-threshold-high` | `0.995` | COMPATIBLE verdict threshold |
| `prjxp.hub.compatibility-threshold-low` | `0.975` | PARTIALLY_COMPATIBLE threshold |
| `prjxp.hub.github-clone-depth` | `1` | Shallow clone depth |
| `prjxp.hub.github-timeout-seconds` | `300` | Git process timeout |
| `prjxp.hub.github-token-key-env` | `PRJXP_HUB_GITHUB_TOKEN_KEY` | Env var name for encryption key |
| `prjxp.hub.github-default-pat` | – | Default GitHub PAT (only the `${PRJXP_HUB_GITHUB_PAT}` reference; the secret lives in `.env`) |

### Search Tuning

| Property | Default | Description |
|----------|---------|-------------|
| `prjxp.mcp.vector.start-score` | `0.95` | Vector threshold ladder start |
| `prjxp.mcp.vector.min-score` | `0.80` | Vector threshold floor |
| `prjxp.mcp.vector.fallback` | `keyword` | Lexical fallback on dead end (`keyword`/`off`) |
| `prjxp.mcp.vector.confidence-score` | `0` | Weak-vector gate, **off by default** (the tool is a reference channel and always renders present vector hits as pointers). Set `> 0` (e.g. `0.85`) to replace weak hits with the keyword fallback |
| `prjxp.ranking.grep` | `fusion` | Grep ranking mode (`fusion`/`legacy`) |
| `prjxp.ranking.weight.name` | `1.0` | Name signal weight |
| `prjxp.ranking.weight.lexical` | `1.0` | Lexical signal weight |
| `prjxp.ranking.weight.structure` | `1.0` | Structure signal weight |
| `prjxp.ranking.weight.frequency` | `1.0` | Frequency signal weight |
| `prjxp.metrics.cache.max-entries` | `512` | Search result cache size |
| `prjxp.metrics.cache.ttl-seconds` | `60` | Search result cache TTL |

### CORS

| Property | Default | Description |
|----------|---------|-------------|
| `mcp.cors.allowed-patterns` | `http://localhost:*` | Comma-separated origin patterns |

---

## Project Configuration (`prjxp.yaml`)

Each project directory contains a `prjxp.yaml` (or `prjxp.yml`) marker file:

```yaml
name: my-project
rootDir: .
jsonlFile: px-chunks.jsonl
chunoWhiteList: java,ts   # default: all extensions supported by the loaded packs (e.g. bas,cls,cs,frm,gd,java,tex,ts,vb)
excludeDirNames: node_modules,.git
sourceDirNames: src
# excludePaths: BOLibrary/**/test/**,BODefinition/data/**   # explicit paths, veto applies everywhere
# sourcePaths: target/generated-sources/**                 # explicit source paths, even below target/build
tibedBatchSize: 32
fulltext: false
liveUpdate: true
# embeddingsFile: my-project-embedded.jsonl   # for pre-embedded imports
# embedDependencies: true
# dependencyDepth: 2
# dependencyWhitelist: com.example
# mavenDependency: com.example:lib:1.0.0     # library origin marker
# gitUrl: https://github.com/org/repo         # GitHub origin marker
# gitToken: v1:...                           # encrypted PAT (never plaintext)
# prompt: |
#   Focus on the service layer.
```

**Path globs** (`excludePaths`, `sourcePaths`) are project-relative, `/`-separated and anchored at
the project root (`**` spans directories, so a submodule needs `**/target/...`). Matching follows
the file system: case-insensitive on Windows, case-sensitive on Linux/macOS. `sourcePaths` only
lifts the directory-name and build-artifact vetos; size/hidden/image/whitelist vetos still apply,
and an explicit `excludePaths` match wins.

---

## Security

- **Secrets**: API keys are stored as `${ENV_VAR}` references in YAML; plaintext values are migrated to a `.env` file on save.
- **GitHub tokens**: Encrypted at rest with AES-256-GCM (PBKDF2 key derivation, 200k iterations). Ciphertext format: `v1:<b64salt>:<b64iv>:<b64ct+tag>`.
- **Archive extraction**: Rejects absolute paths, `..` segments, symlinks, and enforces size/entry limits (zip-slip protection).
- **CORS**: Configurable origin patterns; credentials allowed for `/api/**` and `/mcp`.
- **Path traversal**: All file reads are confined to the project root or docs root.

---

## Docker Deployment

```dockerfile
FROM eclipse-temurin:21-jre
COPY mcp-server.jar /app/mcp-server.jar
VOLUME ["/import", "/projects", "/data", "/libraries", "/github"]
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/mcp-server.jar"]
```

```bash
docker run -d \
  -p 8080:8080 \
  -v ./import:/import \
  -v ./projects:/projects \
  -v ./data:/data \
  -v ./libraries:/libraries \
  -v ./github:/github \
  -e PRJXP_HUB_ENABLED=true \
  -e PRJXP_EMBEDDING_API_KEY_XXXX=sk-... \
  -e PRJXP_HUB_GITHUB_TOKEN_KEY=... \
  mcp-server
```

---

## MCP Client Integration

Connect any MCP-compatible client (e.g., Claude Desktop, Cursor, or a custom agent) to the server:

```json
{
  "mcpServers": {
    "prjxp": {
      "url": "http://localhost:8080/mcp"
    }
  }
}
```

The server supports the MCP protocol version `2025-06-18` and advertises `tools` capability. All 16 tools are available for native function calling.

---

## Result Size Caps

To prevent context-window overflow, all tool results are capped:

| Surface | Cap |
|---------|-----|
| Search results (vectorSearch, grep, readChunks, graph views) | 8,000 chars |
| Reader results (readFile, readBySignature) | 10,000 chars |
| `readFile(full=true)` | 20,000 chars |
| Token-budget tools (graphFile, graphNode, graphSearch, listConfig) | 2,000 tokens default, 4,000 max (≈ 6,000–12,000 chars) |

Truncated results include a hint naming the next step (e.g., "raise `maxEdges`", "use `offset`", "read with `readBySignature`").

---

## Caching

A bounded in-memory LRU cache (`SearchResultCache`) stores search results with a configurable TTL (default 60 s, max 512 entries). The cache is invalidated per-project after every successful pipeline run. Concurrent identical queries may load twice (no stampede lock) — acceptable for this use case.

---

## Troubleshooting

| Symptom | Cause / Fix |
|---------|-------------|
| `No searchable store for project 'X'` | Project not registered or not `READY`. Check `GET /api/projects` for status. |
| `Graph not available, please reindex` | The `graph.json` file is missing. Run a full reindex. |
| `Embedding model incompatible` | The uploaded/imported embeddings were generated with a different model. Re-embed locally or adjust `prjxp.hub.compatibility.*` thresholds. |
| `Parameter 'project' is required` | Every tool requires an explicit project name. Call `listProjects` first. |
| Live update not triggering | Check `prjxp.hub.live-update-enabled`, the project's `liveUpdate` flag, and that the project is `READY`. |
| "Nothing scans" in hub | Verify `prjxp.hub.import-dir` exists and is mounted. Check the startup log line: `Hub import poller active: importDir=...`. |

_This document was generated with Doc|Pipe_

