# 7. Deployment View

## 7.1 Infrastructure Level 1 — Host with Docker

```mermaid
flowchart TB
    subgraph host ["Host machine (Docker)"]
        subgraph single ["Single project (hub mode): one container per project"]
            C1["prjxp image<br/>entry.sh hub<br/>:7007"]
            M1[("/import/<name> = project dir")]
            I1[("/data/lucene-index<br/>= project .prjxp-data (bind mount)")]
        end

        subgraph hub ["Hub mode: one container, many projects"]
            C2["prjxp image<br/>entry.sh hub<br/>:7008 (recommended)"]
            M2[("/import = tar drops /<br/>live projects mount")]
            P2[("/projects — extracted<br/>volume prjxp-projects")]
            D2[("/data — shared Lucene index<br/>+ live JSONL · volume prjxp-hub-data")]
        end

        LP[("language pack plugins<br/>/app-source/language-packs<br/>(mount, never baked in)")]
        EMB["Embedding provider on host<br/>e.g. LM Studio :1234 (GPU)"]
    end

    M1 --- C1
    I1 --- C1
    M2 & P2 & D2 --- C2
    LP --- C1 & C2
    C1 <-->|"host.docker.internal"| EMB
    C2 <-->|"host.docker.internal"| EMB

    AI["AI clients: opencode, Copilot"] <-->|"MCP / REST"| C1 & C2
```

**Single image, three entry modes** (`entry.sh`): `chunk`, `embed`, `hub`.
The image contains the three fat JARs (`chunk-norris-all.jar`, `tibed-all.jar`,
`mcp-server-all.jar`) plus the entry script; `application.yaml.docker` is baked in as
fallback configuration (a project-provided `application.yml/.yaml` under `/app-source`
takes precedence via `SPRING_CONFIG_LOCATION`).

## 7.2 Container Anatomy & Assignment of Building Blocks

| Element | Single project (hub) | Multi-project hub |
|---|---|---|
| `chunk-norris-all.jar` | separate process (`entry.sh chunk`) — pre-builds the index, the hub then serves it (self-heal → READY) | **in-process** bean of mcp-server (CLI runner off) |
| `tibed-all.jar` | separate process (`entry.sh embed`) — same as above | **in-process** bean of mcp-server (CLI runner off) |
| `mcp-server-all.jar` | serves MCP/REST on `SERVER_PORT` (7007) | same, on 7008 (recommended) |
| Embedding server | external OpenAI-compatible endpoint on the host (compose default: LM Studio at `host.docker.internal:1234`) | same |
| Project source | `/import/<name>` (bind mount of the project dir, `prjxp.yaml` marker) | `/import` (tars / live dirs) + `/projects` (extracted snapshots) |
| Lucene index | `.prjxp-data` (bind-mounted at `/data/lucene-index`) | shared: `/data/lucene-index` (named volume), project-stamped chunks |
| JSONL artifacts | `.prjxp-data/chunks` in the project dir | hub-managed: `/data/chunks/<name>.jsonl` (never into live trees) |
| Language pack plugins | `/app-source/language-packs` (volume; default of `prjxp.language-packs.dir`) | same — plugins are mounted at runtime, **never baked into the image** |

**JVM tuning:** `JAVA_OPTS="-XX:+UseG1GC -XX:MaxRAMPercentage=75.0 --add-modules jdk.incubator.vector"`
(vector incubator module for Lucene KNN performance).

## 7.3 Configuration via Environment Variables

| Variable | Default | Purpose |
|---|---|---|
| `LUCENE_INDEX_PATH` | `/data/lucene-index` (both) — backing store differs: project's `.prjxp-data` bind mount (single) vs named volume (hub) | Index directory |
| `LUCENE_VECTOR_DIMENSION` | `1024` | Dimension of the shared index — must be identical for every embedding model used across projects |
| `SERVER_PORT` | `7007` (hub: `7008` recommended) | HTTP port for MCP/REST/UI |
| `EMBEDDING_API_BASE_URL` / `PRJXP_EMBEDDING_API_BASE_URL` | `${LM_STUDIO_URL}` | OpenAI-compatible embedding endpoint |
| `EMBEDDING_MODEL_NAME` / `EMBEDDING_API_KEY` | `mxbai-embed-large-v1` / — | **Global default** model + key; a project's `prjxp.yaml` may override them |
| `PRJXP_EMBEDDING_QUERYPROMPT` | `"Represent this sentence for searching relevant passages: "` | Prefix for retrieval queries; `""` for models that need none (bge-m3/e5) |
| `PRJXP_HUB_IMPORT_DIR` / `PRJXP_HUB_PROJECTS_ROOT` | `/import` / `/projects` | Hub directories |
| `PRJXP_HUB_SCAN_EXCLUDE_DIR_NAMES` | `.git,.svn,.hg,node_modules` | Dir names the live scan never enters (add `branches,tags,…`) |
| `PRJXP_HUB_SCAN_MAX_DEPTH` | `8` | Recursion cap below `/import` (safety net for broad mounts) |
| `PRJXP_TRANSFER_PASSWORD` | — | Password for encrypted JSONL transfer (AES-256-GCM) |
| `PRJXP_LANGUAGE_PACKS_DIR` | `./language-packs` (→ `/app-source/language-packs`) | Plugin JAR directory for external LanguagePacks (chunking + retrieval) |
| `GEMINI_API_KEY` etc. | — (CI secrets / `.env`) | Chat model keys for docpipe/questioner |

> **Tip (broad mounts):** mount `./import` as narrowly as possible. A whole "projects
> drive" forces every 5s poll to recursively walk all sibling repos; use the exclude/depth
> settings or `.prjxp-exclude` marker files as mitigations.

## 7.4 Deployment Topology — Hub (docker-compose)

```mermaid
flowchart LR
    subgraph compose ["docker compose up -d hub"]
        H["prjxp image, command: hub<br/>ports 7008:7008"]
    end
    V1[("bind mount<br/> PROJECTS_HOME:/import")]
    V2[("named volume prjxp-projects<br/> /projects")]
    V3[("named volume prjxp-hub-data<br/> /data")]
    V4[("bind mount<br/> ./language-packs:/app-source/language-packs")]
    H --- V1 & V2 & V3 & V4
```

## 7.5 Local Development (no Docker)

- **Run:** `./gradlew :chunk-norris:run`, `:tibed:run`, `:mcp-server:run`,
  `:docpipe:run` (each module is a Gradle `application`).
- **Config:** per-module `src/main/resources/application.yaml` (dev defaults, e.g. Ollama
  on the LAN) + root `application.yaml` + `.env` (dotenv-java loads it into system
  properties before Spring starts).
- **Test:** `./gradlew build` (compiles + tests + JaCoCo verification against ratchets);
  single module: `./gradlew :<module>:test`.
- **Fat JAR:** `./gradlew :chunk-norris:shadowJar` etc. (see [02](02_architecture_constraints.md) § 2.4
  for the Spring metadata merge requirements).

## 7.6 CI/CD (GitHub Actions)

- `gradle-build.yml`: on push/PR to main — JDK 21 Temurin, `./gradlew build`
  (with `GEMINI_API_KEY` secret for docpipe tests); a release job runs on tags.
- Docker images are built locally (`./prjxp rebuild` / `docker compose build`) — no
  registry publishing in the current setup.
