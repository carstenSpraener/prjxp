# Docker

PRJXP ships as a self-hosted Docker stack. The `docker-compose.yml` orchestrates three containers (reverse proxy, frontend, hub) on a shared bridge network. This chapter covers the image build pipeline, service topology, configuration, data persistence, update procedures, and reverse-proxy setup.

## Image Build Stages

The `Dockerfile` uses a four-stage multi-arch build. All build stages run on `$BUILDPLATFORM` (the native runner architecture) to avoid QEMU emulation overhead; only the final runtime stage is built per target platform (`linux/amd64`, `linux/arm64`).

| Stage | Base Image | Purpose | Cache Invalidation Trigger |
|-------|-----------|---------|---------------------------|
| `gradle-wrapper` | `eclipse-temurin:21-jdk-jammy` | Downloads the Gradle distribution via the wrapper | Only when `gradlew` or `gradle/wrapper/` files change |
| `gradle-deps` | `gradle-wrapper` | Resolves all module dependencies into the Gradle cache | Only when `settings.gradle`, `build.gradle`, `libs.versions.toml`, or any module `build.gradle` changes |
| `app-builder` | `gradle-deps` | Compiles the three fat JARs (`shadowJar`) | Every source change |
| *(final)* | `eclipse-temurin:21-jre-jammy` | Runtime image with JRE, git, JARs, docs, entrypoint | Any of the above |

### What the final image contains

- **Three fat JARs** (copied from `app-builder`):
  - `/app/chunk-norris-all.jar`
  - `/app/tibed-all.jar`
  - `/app/mcp-server-all.jar`
- **Documentation** at `/app/doc` (from `mcp-server/doc/`)
- **Entrypoint script** at `/app/entry.sh`
- **Fallback configuration** at `/app/application.yaml` (baked from `docker/application.yaml.docker`)
- **System packages**: `ca-certificates`, `curl`, `git` (required for GitHub clone/pull)
- **Pre-created directories**: `/import`, `/projects`, `/github`, `/app-source/language-packs`

### Entry point and run modes

`/app/entry.sh` accepts a single mode argument (default `hub`):

| Mode | JAR Executed | Behaviour |
|------|-------------|-----------|
| `hub` | `mcp-server-all.jar` | Starts the full server (in-process pipeline, import watcher). Exports `PRJXP_HUB_ENABLED=true`. |
| `chunk` | `chunk-norris-all.jar` | One-shot chunking pipeline; exits on completion. |
| `embed` | `tibed-all.jar` | One-shot embedding pipeline; exits on completion. |

The script performs two preparatory steps before dispatching:

1. **`seed_config_file`** – On first start (empty `/app-source` volume), copies `/app/application.yaml` to `${PRJXP_CONFIG_FILE:-/app-source/application.yaml}` so the setup wizard writes to the persistent volume rather than the ephemeral image layer.
2. **`load_runtime_env_file`** – Sources `${PRJXP_ENV_FILE:-/data/prjxp.env}` if it exists. The file may only *add* variables; values already present in the environment (from compose `environment:` or the shell) take precedence. This prevents host-oriented relative paths from clobbering container-specific absolute paths.

Configuration resolution order at runtime:

1. `${PRJXP_CONFIG_FILE:-/app-source/application.yaml}` (or `.yml` variant)
2. Fallback: `/app/application.yaml` (baked-in)

The resolved path is passed to the JVM as `-Dspring.config.location=file:<path>`.

## Services

The `docker-compose.yml` defines three services on the `prjxp-network` bridge network:

### `apache-proxy`

| Property | Value |
|----------|-------|
| Image | `httpd:2.4-alpine` |
| Container name | `prjxp-apache-proxy` |
| Published port | `${APACHE_PORT:-80}:80` |
| Config volumes | `./docker/apache-httpd.conf` → `/usr/local/apache2/conf/httpd.conf` |
| | `./docker/apache-proxy.conf` → `/usr/local/apache2/conf/extra/prjxp-proxy.conf` |
| Command | `apachectl -D FOREGROUND` |
| Depends on | `frontend` |
| Extra hosts | `host.docker.internal:host-gateway` |

### `frontend`

| Property | Value |
|----------|-------|
| Image | `ghcr.io/carstenspraener/prjxp-frontend:${PRJXP_VERSION:-latest}` |
| Container name | `prjxp-frontend` |
| Exposed port | `8080` (internal only; reached via `apache-proxy`) |
| Environment | `PRJXP_HUB_URL` (default `http://hub:7007`) |
| Depends on | `hub` |
| Local build fallback | `context: ./frontend`, `dockerfile: Dockerfile` |

### `hub`

| Property | Value |
|----------|-------|
| Image | `ghcr.io/carstenspraener/prjxp-hub:${PRJXP_VERSION:-latest}` |
| Container name | `prjxp-hub` |
| Command | `["hub"]` |
| Published port | `${HUB_PORT:-7007}:7007` (MCP endpoint: `http://localhost:7007/mcp`) |
| Exposed port | `7007` (internal) |
| Env file | `${PRJXP_ENV_FILE:-./.env}` |
| Extra hosts | `host.docker.internal:host-gateway` |
| Depends on | *(none; `frontend` depends on it)* |
| Local build fallback | `context: .`, `dockerfile: Dockerfile` |

## Environment Variables

### Dockerfile defaults (baked into the image)

| Variable | Default | Purpose |
|----------|---------|---------|
| `SPRING_CONFIG_LOCATION` | `file:/app/` | Overridden at runtime by `entry.sh` |
| `LUCENE_INDEX_PATH` | `.prjxp-data/lucene-index` | Relative; overridden by compose to `/data/lucene-index` |
| `LUCENE_VECTOR_DIMENSION` | `1024` | Embedding vector size |
| `JAVA_OPTS` | `-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 --add-modules jdk.incubator.vector` | JVM tuning for containers |
| `SERVER_PORT` | `7007` | HTTP listen port |

### Compose `hub` service overrides

| Variable | Default | Purpose |
|----------|---------|---------|
| `PRJXP_ENV_FILE` | `/data/prjxp.env` | Runtime env file (additive only) |
| `LUCENE_INDEX_PATH` | `/data/lucene-index` | Absolute path on the persistent data volume |
| `LUCENE_VECTOR_DIMENSION` | `1024` | Override if your embedding model uses a different dimension |
| `PRJXP_HUB_IMPORT_DIR` | `/import` | Directory for uploaded project archives |
| `PRJXP_HUB_PROJECTS_ROOT` | `/projects` | Root for extracted project trees |
| `PRJXP_HUB_SCAN_EXCLUDE_DIR_NAMES` | `.git,.svn,.hg,node_modules,branches,tags,.idea,.vs` | Directories skipped during source scanning |
| `PRJXP_HUB_SCAN_MAX_DEPTH` | `8` | Maximum directory depth for the scanner |
| `PRJXP_HUB_GITHUB_TOKEN_KEY` | *(empty)* | Passphrase for encrypting per-project GitHub PATs (private repos) |
| `PRJXP_HUB_GITHUB_PAT` | *(empty)* | Default GitHub PAT for imports; the setup wizard writes it to `.env`, the YAML references it |
| `SERVER_PORT` | `7007` | HTTP listen port |
| `EMBEDDING_API_BASE_URL` | `http://host.docker.internal:1234/v1` | External embedding provider (e.g. LM Studio) |
| `EMBEDDING_MODEL_NAME` | `mxbai-embed-large-v1` | Global default embedding model (a project's `prjxp.yaml` may override it) |
| `PRJXP_EMBEDDING_QUERYPROMPT` | `"Represent this sentence for searching relevant passages: "` | Prefix for retrieval queries; set `""` for models that need none (bge-m3/e5) |
| `EMBEDDING_API_KEY` | `dummy` | API key for the embedding endpoint |
| `MCP_CORS_ALLOWED_PATTERNS` | `http://10.*.*.*,http://172.16.*.*,http://192.16.*.*,http://localhost:*` | Comma-separated CORS origin patterns (no spaces) |
| `PRJXP_DOCS_DIR` | `/app/doc` | Docs browser source directory |

### Compose `frontend` service

| Variable | Default | Purpose |
|----------|---------|---------|
| `PRJXP_HUB_URL` | `http://hub:7007` | API proxy upstream (scheme + service + port) |

### `application.yaml` (baked-in fallback)

Key settings referenced by the hub:

| Key | Default | Notes |
|-----|---------|-------|
| `prjxp.embedding.type` | `OPEN_AI` | Embedding provider type |
| `prjxp.embedding.apiBaseURL` | `${EMBEDDING_API_BASE_URL:http://host.docker.internal:1234/v1}` | |
| `prjxp.embedding.modelName` | `${EMBEDDING_MODEL_NAME:mixedbread-ai/mxbai-embed-large-v1}` | |
| `prjxp.embedding.timeout` | `180` | Seconds |
| `prjxp.embedding.maxSegmentsPerBatch` | `250` | Max texts per embedding HTTP request |
| `prjxp.chatModels[*].serverType` | `lm-studio` | Three stereotypes: `detailed`, `documentation`, `javadoc` |
| `prjxp.chatModels[*].bodyProperties.enable_thinking` | `false` | Disables Qwen3 thinking mode (breaks tool-calling) |
| `prjxp.mcp-servers[0].url` | `${PRJXP_HUB_URL:http://localhost:7007/mcp}` | |
| `prjxp.docs.dir` | `${PRJXP_DOCS_DIR:/app/doc}` | |
| `mcp.cors.allowed-patterns` | `${MCP_CORS_ALLOWED_PATTERNS:...}` | |
| `server.port` | `${SERVER_PORT:7007}` | |
| `server.forward-headers-strategy` | `framework` | Required behind a reverse proxy |
| `spring.servlet.multipart.max-file-size` | `2GB` | Must be ≥ `prjxp.hub.max-tar-bytes` |
| `spring.servlet.multipart.max-request-size` | `2GB` | |
| `spring.ai.mcp.server.protocol` | `STREAMABLE` | |

> **Note:** Environment variable names in `application.yaml` must match exactly (no `PRJXP_` prefix for embedding keys). The compose `environment:` block and the Dockerfile `ENV` directives supply the values.

## Volumes and Data Persistence

### Named volumes (Docker-managed)

| Volume | Mounted At | Contents |
|--------|-----------|----------|
| `prjxp-projects` | `/projects` | Extracted project trees (persistent) |
| `prjxp-github` | `/github` | Cloned GitHub repositories (persistent) |
| `prjxp-hub-data` | `/data` | Lucene index (`/data/lucene-index`), runtime env file (`/data/prjxp.env`) |
| `prjxp-hub-config` | `/app-source` | Editable `application.yaml` (setup wizard state, `prjxp.setup-completed` marker) |

### Bind mounts (host directories)

| Host Path | Container Path | Purpose |
|-----------|---------------|---------|
| `${PROJECTS_HOME:-./import}` | `/import` | Upload destination for project archives |
| `./language-packs` | `/app-source/language-packs` | External Language Pack plugin JARs (loaded at startup, never baked into the image) |
| *(optional)* `./my-docs` | `/app/doc` | Override baked-in docs without rebuilding |

### Dockerfile `VOLUME` declarations

The image declares three volumes so that Docker creates anonymous volumes if no explicit mount is provided:

- `/app-source`
- `/app-source/.prjxp-data/lucene-index`
- `/app-source/language-packs`

In the compose file these are superseded by the named volumes and bind mounts listed above.

### Why `/app-source` must be a volume

The baked-in `/app/application.yaml` lives in the image layer. On container recreation (e.g. after `docker compose up -d` following an image update), the image layer is replaced. The setup wizard writes `prjxp.setup-completed` and other user settings to `/app-source/application.yaml`; without a volume, those values would be lost and the wizard would re-appear on every restart.

### Why the hub restarts itself after setup

`PrjXPConfig` is bound once at startup and the global `EmbeddingModel` bean is created from it, so saved setup values are inert until a new process starts. `POST /api/hub/restart` shuts the hub down with exit code 0 after the response is flushed, and the setup wizard polls `/api/setup/status` until the restarted instance reports `restartRequired: false`, then completes. That requires `restart: unless-stopped` on the `hub` service (set in the shipped `docker-compose.yml`); without it the container stays down after the restart. On a bare `java -jar` there is no supervisor — the wizard then shows that the backend is unreachable and asks you to relaunch the process.

## Updating the Stack

### Pulling a new release

Release images are published to GHCR on every `v*` tag:

```bash
# Set the version in your .env file
echo "PRJXP_VERSION=1.4.2" >> .env

# Pull the new images and recreate containers
docker compose pull
docker compose up -d
```

`docker compose pull` fetches the tagged images from `ghcr.io/carstenspraener/prjxp-hub` and `ghcr.io/carstenspraener/prjxp-frontend`. The `build:` blocks in the compose file serve as a local development fallback (`docker compose build`); in production you should rely on `pull`.

### Updating the documentation without rebuilding

The docs browser reads from `/app/doc` (configurable via `PRJXP_DOCS_DIR`). To update documentation without rebuilding the image, bind-mount a directory containing your generated docs (e.g. DocPipe output):

```yaml
# In docker-compose.yml, under the hub service volumes:
volumes:
  - ./my-docs:/app/doc
```

Then restart the hub:

```bash
docker compose up -d hub
```

### Updating configuration

- **Runtime settings** (embedding URL, model name, API key, CORS patterns): edit the `environment:` block in `docker-compose.yml` or the `.env` file, then `docker compose up -d`.
- **Full application config**: edit `/app-source/application.yaml` (the `prjxp-hub-config` volume). The setup wizard and the UI write here.
- **Additive runtime variables**: place key=value pairs in `/data/prjxp.env` (the `prjxp-hub-data` volume). These are sourced by `entry.sh` but cannot override values already set by compose `environment:` or the Dockerfile `ENV`.

### Language Pack plugins

Drop plugin JARs (e.g. `lp-typescript-plugin.jar`, `lp-visualbasic-plugin.jar`, `lp-csharp-plugin.jar`, `lp-gdscript-plugin.jar`, `lp-mathematics-plugin.jar`, `lp-cobol-plugin.jar`, `lp-jcl-plugin.jar`, `lp-pl1-plugin.jar`) into the `./language-packs` directory on the host. They are loaded at hub startup from `/app-source/language-packs` and are never baked into the image.

## Reverse Proxy

The `apache-proxy` service (Apache HTTP 2.4 on Alpine) terminates external traffic and forwards to the `frontend` container on port `8080`.

### Configuration files

Two files are bind-mounted into the proxy container:

| Host File | Container Path | Role |
|-----------|---------------|------|
| `./docker/apache-httpd.conf` | `/usr/local/apache2/conf/httpd.conf` | Main Apache configuration |
| `./docker/apache-proxy.conf` | `/usr/local/apache2/conf/extra/prjxp-proxy.conf` | PRJXP-specific proxy directives |

### Published port

The proxy listens on `${APACHE_PORT:-80}` on the host. Set `APACHE_PORT` in your `.env` if port 80 is occupied:

```bash
# .env
APACHE_PORT=8080
```

### CORS behind a reverse proxy

Browsers send an `Origin` header on `POST`/`PUT`/`DELETE` requests to the MCP endpoint. Origins not matching `MCP_CORS_ALLOWED_PATTERNS` are rejected with HTTP 403. When deploying behind a reverse proxy with a public hostname, add that origin:

```bash
# .env
MCP_CORS_ALLOWED_PATTERNS="http://localhost:*,https://my-host.example.com"
```

> **Important:** Separate patterns with commas and do **not** include spaces after commas.

The hub also sets `server.forward-headers-strategy: framework` in `application.yaml`, which tells Spring Boot to honour `X-Forwarded-*` headers injected by the proxy.

### Host-to-container reachability

Both `apache-proxy` and `hub` declare:

```yaml
extra_hosts:
  - "host.docker.internal:host-gateway"
```

This allows the containers to reach services running on the Docker host (e.g. an LM Studio instance on `http://host.docker.internal:1234/v1`) regardless of the host's actual IP.

_This document was generated with Doc|Pipe._

