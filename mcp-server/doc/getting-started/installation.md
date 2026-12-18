# Installation

This chapter covers how to deploy the PRJXP Hub as a self-hosted Docker Compose stack. The Hub provides a web UI for importing projects, running the chunk → embed → retrieve pipeline, and answering questions about your codebase via retrieval-augmented generation.

## Prerequisites

Before starting the stack, ensure the following are available on the host:

- **Docker Engine** with the **Docker Compose** plugin (v2).
- **An embedding model endpoint** reachable from the container. The default configuration points to an LM Studio instance on the host:

  ```
  EMBEDDING_API_BASE_URL=http://host.docker.internal:1234/v1
  EMBEDDING_MODEL_NAME=mxbai-embed-large-v1
  ```

  Adjust these values in your `.env` file to match your actual provider (e.g., Ollama, a hosted API).

- **Optional – GitHub Personal Access Token (PAT):** Required only if you import private repositories. The setup wizard writes the token into `.env` and keeps only the reference in `application.yaml`:
  ```
  PRJXP_HUB_GITHUB_PAT=ghp_...
  # application.yaml: prjxp.hub.github-default-pat: ${PRJXP_HUB_GITHUB_PAT}
  ```
  You must also supply a passphrase for encrypting per-project tokens:
  ```
  PRJXP_HUB_GITHUB_TOKEN_KEY=your-encryption-passphrase
  ```

- **Optional – Language Pack plugin JARs:** Place external language-pack JARs (`lp-csharp-plugin.jar`, `lp-gdscript-plugin.jar`, `lp-visualbasic-plugin.jar`, `lp-typescript-plugin.jar`, `lp-mathematics-plugin.jar`, `lp-cobol-plugin.jar`, `lp-jcl-plugin.jar`, `lp-pl1-plugin.jar`) in a `./language-packs` directory next to your `docker-compose.yml`. They are loaded at startup and are never baked into the image.

- **Optional – Custom documentation:** To serve your own docs in the in-app browser without rebuilding the image, prepare a directory (e.g., DocPipe output) that you will bind-mount onto `/app/doc` (see the volume section below).

Create a `.env` file in the same directory as `docker-compose.yml` with at minimum:

```bash
# .env
PRJXP_VERSION=latest
APACHE_PORT=80
HUB_PORT=7007
LUCENE_VECTOR_DIMENSION=1024
EMBEDDING_API_BASE_URL=http://host.docker.internal:1234/v1
EMBEDDING_MODEL_NAME=mxbai-embed-large-v1
EMBEDDING_API_KEY=dummy
```

## Starting the Stack

From the directory containing `docker-compose.yml`:

```bash
docker compose up -d
```

This pulls the prebuilt images from GHCR (published on every `v*` tag) and starts all three containers on the `prjxp-network` bridge network:

| Container | Image | Role |
|-----------|-------|------|
| `prjxp-apache-proxy` | `httpd:2.4-alpine` | Reverse proxy; the single public entry point |
| `prjxp-frontend` | `ghcr.io/carstenspraener/prjxp-frontend:${PRJXP_VERSION}` | Web UI (served on internal port 8080) |
| `prjxp-hub` | `ghcr.io/carstenspraener/prjxp-hub:${PRJXP_VERSION}` | Backend: in-process pipeline, import watcher, MCP endpoint |

To stop and remove the stack (volumes are preserved):

```bash
docker compose down
```

To also remove named volumes (destroys all project data, indexes, and configuration):

```bash
docker compose down -v
```

## Services and Ports

The stack exposes a single public port on the host. Internal traffic flows over the `prjxp-network` bridge network.

| Service | Host Port | Internal Port | Purpose |
|---------|-----------|---------------|---------|
| `apache-proxy` | `${APACHE_PORT:-80}` | 80 | Reverse proxy → routes to frontend and hub |
| `frontend` | *(not published)* | 8080 | Web UI; proxies API calls to `hub:7007` |
| `hub` | `${HUB_PORT:-7007}` | 7007 | MCP endpoint (`http://localhost:7007/mcp`) and REST API |

The frontend container receives the upstream address via:

```
PRJXP_HUB_URL=http://hub:7007
```

Override this in `.env` if your backend runs under a different service name or port.

The Apache proxy uses two configuration files mounted from `./docker/`:

- `apache-httpd.conf` → `/usr/local/apache2/conf/httpd.conf`
- `apache-proxy.conf` → `/usr/local/apache2/conf/extra/prjxp-proxy.conf`

Both the proxy and the hub declare `extra_hosts: ["host.docker.internal:host-gateway"]` so that `host.docker.internal` resolves to the Docker host (required for reaching an embedding model running on the host).

## Data Volumes and Persistence

All persistent state lives in named Docker volumes or bind mounts. The table below maps each volume to its container path and purpose.

| Volume / Mount | Container Path | Contents |
|----------------|----------------|----------|
| `prjxp-hub-config` (named) | `/app-source` | Editable `application.yaml` (setup-wizard state, `prjxp.setup-completed` marker). Seeded from the baked-in `/app/application.yaml` on first start. |
| `prjxp-hub-data` (named) | `/data` | Lucene index (`/data/lucene-index`), runtime `.env` (`/data/prjxp.env`). |
| `prjxp-projects` (named) | `/projects` | Imported project working copies. |
| `prjxp-github` (named) | `/github` | Cloned GitHub repositories (persistent across restarts). |
| `${PROJECTS_HOME:-./import}` (bind) | `/import` | Staging directory for files you drop in for import. |
| `./language-packs` (bind) | `/app-source/language-packs` | External language-pack plugin JARs. |

### Why the config must be a volume

The baked-in `/app/application.yaml` lives in the image layer. Without the `prjxp-hub-config` volume, the setup wizard would write to the ephemeral image layer, and every container recreation would reset the wizard. The `entry.sh` script seeds `/app-source/application.yaml` from the baked-in fallback on first start, after which the wizard's values (including `prjxp.setup-completed`) survive restarts.

### Updating documentation without a rebuild

The in-app docs browser reads from `/app/doc` (baked in from `mcp-server/doc`). To swap in your own docs (e.g., DocPipe output) without rebuilding the image, add a bind mount to the `hub` service:

```yaml
volumes:
  - ./my-docs:/app/doc
```

## Configuration

The Hub reads its Spring Boot configuration from a priority chain resolved by `entry.sh`:

1. `/app-source/application.yaml` (or `.yml`) — the editable file on the `prjxp-hub-config` volume.
2. `/app/application.yaml` — the baked-in fallback (`docker/application.yaml.docker`).

The working directory inside the container is `/app-source`, so relative paths in the config resolve against that directory.

### Key environment variables (set in `docker-compose.yml` / `.env`)

| Variable | Default | Description |
|----------|---------|-------------|
| `SERVER_PORT` | `7007` | Port the Hub listens on. |
| `LUCENE_INDEX_PATH` | `/data/lucene-index` | Location of the Lucene index on the persistent data volume. |
| `LUCENE_VECTOR_DIMENSION` | `1024` | Dimensionality of embedding vectors. Must match your model. |
| `EMBEDDING_API_BASE_URL` | `http://host.docker.internal:1234/v1` | Base URL of the embedding provider. |
| `EMBEDDING_MODEL_NAME` | `mxbai-embed-large-v1` | Global default embedding model; a project's `prjxp.yaml` may declare its own. |
| `PRJXP_EMBEDDING_QUERYPROMPT` | `"Represent this sentence for searching relevant passages: "` | Prefix for retrieval queries; `""` for models that need none (bge-m3/e5). |
| `EMBEDDING_API_KEY` | `dummy` | API key (use a real key for hosted providers). |
| `PRJXP_HUB_IMPORT_DIR` | `/import` | Directory watched for new imports. |
| `PRJXP_HUB_PROJECTS_ROOT` | `/projects` | Root for imported project copies. |
| `PRJXP_HUB_SCAN_EXCLUDE_DIR_NAMES` | `.git,.svn,.hg,node_modules,branches,tags,.idea,.vs` | Directory names skipped during code scanning. |
| `PRJXP_HUB_SCAN_MAX_DEPTH` | `8` | Maximum directory depth for the scanner. |
| `PRJXP_HUB_GITHUB_TOKEN_KEY` | *(empty)* | Passphrase for encrypting per-project GitHub PATs. |
| `PRJXP_HUB_GITHUB_PAT` | *(empty)* | Default GitHub PAT; written to `.env` by the setup wizard, referenced from `application.yaml`. |
| `MCP_CORS_ALLOWED_PATTERNS` | `http://10.*.*.*,http://172.16.*.*,http://192.16.*.*,http://localhost:*` | Comma-separated CORS origins (no spaces). Add your public hostname when behind a reverse proxy. |
| `PRJXP_DOCS_DIR` | `/app/doc` | Directory for the in-app docs browser. |
| `JAVA_OPTS` | `-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 --add-modules jdk.incubator.vector` | JVM flags for the container. |

> **Note:** The embedding variables (`EMBEDDING_API_BASE_URL`, `EMBEDDING_MODEL_NAME`, `EMBEDDING_API_KEY`) must use the exact names referenced in `application.yaml.docker` (no `PRJXP_` prefix).

### Runtime `.env` file

The Hub also sources `/data/prjxp.env` (on the `prjxp-hub-data` volume) at startup. This file can **add** variables but never override values already set by the Compose `environment` block or the shell. This prevents host-oriented values (e.g., a relative `LUCENE_INDEX_PATH` for local `java -jar` use) from clobbering container-specific settings.

## Verifying a Healthy Startup

After `docker compose up -d`, confirm each container is running:

```bash
docker compose ps
```

Expected output (all three `STATUS` columns show `Up`):

```
NAME                IMAGE                                          STATUS
prjxp-apache-proxy  httpd:2.4-alpine                               Up
prjxp-frontend      ghcr.io/carstenspraener/prjxp-frontend:latest  Up
prjxp-hub           ghcr.io/carstenspraener/prjxp-hub:latest       Up
```

Check the Hub logs for a clean Spring Boot startup and the MCP endpoint registration:

```bash
docker compose logs -f hub
```

A healthy startup shows the Spring Boot banner, the Lucene index opening (or creating) at `/data/lucene-index`, and the server listening on port `7007`.

Test the MCP endpoint from the host:

```bash
curl -s http://localhost:7007/mcp
```

Open the web UI in a browser:

```
http://localhost
```

(Or `http://localhost:${APACHE_PORT}` if you changed the Apache port.)

On first launch the setup wizard appears. Complete it to write `prjxp.setup-completed` into `/app-source/application.yaml`. Subsequent restarts skip the wizard.

The saved values are bound at startup (`PrjXPConfig` and the global `EmbeddingModel`), so the wizard activates them by restarting the hub (`POST /api/hub/restart`) and only reports the setup as finished once the restarted instance confirms them. The `hub` service needs `restart: unless-stopped` in your Compose file (the shipped `docker-compose.yml` sets it), otherwise the container stays down after that restart.

If the Hub container is not `Up`, inspect its logs for common issues:

- **Embedding provider unreachable** – verify `EMBEDDING_API_BASE_URL` is reachable from the container (`docker compose exec hub curl -s $EMBEDDING_API_BASE_URL/models`).
- **CORS rejection (403)** – add your public hostname to `MCP_CORS_ALLOWED_PATTERNS` in `.env`, then `docker compose up -d` to recreate the container.
- **Lucene dimension mismatch** – ensure `LUCENE_VECTOR_DIMENSION` matches the output dimension of your embedding model.

_This document was generated with Doc|Pipe._

