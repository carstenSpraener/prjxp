# prjxp-embed — optional bundled embedding endpoint

A convenience Docker image that serves **one OpenAI-compatible embedding endpoint**
with two models already baked in:

| Model ID (`/v1/models`) | Aliases accepted | Source | Dimension | License |
|---|---|---|---|---|
| `bge-m3` | `BAAI/bge-m3` | `BAAI/bge-m3` @ `5617a9f6` | 1024 | MIT |
| `mxbai-embed-large-v1` | `mxbai-embed-large`, `mixedbread-ai/mxbai-embed-large-v1` | `mixedbread-ai/mxbai-embed-large-v1` @ `b33106f5` | 1024 | Apache-2.0 |

The model weights are downloaded at **image build time** and stored in `/models`
inside the image. A container started from GHCR needs **no Hub access and no
download** — it works offline once pulled.

## How it works

```
prjxp-embed container
  :80   Go gateway (static binary)  GET /v1/models · POST /v1/embeddings · GET /health
  :8080 TEI BAAI/bge-m3             (internal, 127.0.0.1 only)
  :8081 TEI mixedbread-ai/mxbai-embed-large-v1 (internal, 127.0.0.1 only)
```

- [Hugging Face Text Embeddings Inference (TEI)](https://huggingface.co/docs/text-embeddings-inference)
  1.10 runs one model per process.
- The lightweight gateway routes `POST /v1/embeddings` by the request's `model`
  field, exposes `GET /v1/models` (which TEI lacks, so prjxp's setup wizard can
  discover the models), and aggregates both TEI health checks under `GET /health`.
- Unknown or disabled models receive an OpenAI-style `404` error; TEI responses
  pass through unchanged.

## Image variants and tags

Published on every release tag `v*`:

| Image tag | Architectures | Base | Hardware |
|---|---|---|---|
| `ghcr.io/carstenspraener/prjxp-embed:vX.Y.Z-cpu` | `linux/amd64`, `linux/arm64` | TEI `cpu-1.10` / `cpu-arm64-1.10` | CPU only (arm64 includes Apple Silicon Docker) |
| `ghcr.io/carstenspraener/prjxp-embed:vX.Y.Z-cuda` | `linux/amd64` | TEI `cuda-1.10` | NVIDIA GPU, compute capability ≥ 7.5 (Turing/RTX 20xx or newer), driver with CUDA ≥ 12.2 |
| `:latest-cpu`, `:latest-cuda` | same | same | moved only by final (non pre-release) tags |

CUDA requires the [NVIDIA Container Toolkit](https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/install-guide.html).
There is no GPU/Metal acceleration on Apple Silicon; use `-cpu` there.

Approximate download/image sizes: CPU ~3–4 GB, CUDA ~6–7 GB (both models included).

## Windows with an NVIDIA GPU

Docker Desktop on Windows reaches the GPU only through the **WSL 2 backend**; a
Hyper-V backend has no GPU support at all. If the container starts and stops
immediately, check these in order:

```powershell
docker compose version                                  # must be V2 (docker compose, not docker-compose)
docker run --rm --gpus all ghcr.io/carstenspraener/prjxp-embed:vX.Y.Z-cuda nvidia-smi
docker logs prjxp-embed --tail 50
docker inspect prjxp-embed --format '{{.State.ExitCode}}'
```

| Symptom | Cause | Fix |
|---|---|---|
| `could not select device driver "" with capabilities: [[gpu]]` | GPU not passed to the container | Settings → General → **Use the WSL 2 based engine**; Docker Desktop current; use Compose V2 (V1 ignores `deploy.resources.reservations.devices` silently) |
| `nvidia-smi` fails inside the container | Windows driver older than CUDA ≥ 12.2, or Hyper-V backend | update the driver, switch to WSL 2 |
| container exits right after start, log names a child status | the CUDA wrapper found no router for the GPU's compute capability (needs ≥ 7.5) or the model files are missing | check `nvidia-smi --query-gpu=compute_cap --format=csv`, reduce `EMBEDDING_MODELS` to one model |
| exit code 137 | WSL 2 VM too small for two models on the GPU | `%UserProfile%\.wslconfig` → `[wsl2]` `memory=16GB`, or one model |
| `docker compose up` fails at the port mapping | Windows reserves dynamic port ranges that can include 8080 | `netstat -ano \| findstr :8080`, then pick another `EMBEDDING_PORT` |

Building the image locally on Windows: `entrypoint.sh` and the `Dockerfile` are
pinned to LF in `.gitattributes`, and the `Dockerfile` strips a stray `\r` anyway —
without that, a CRLF checkout produces `bad interpreter: /usr/bin/env bash\r` and
the container dies before its first log line.

## Usage with prjxp Compose

The base `docker-compose.yml` is unchanged: its default external embedding
configuration (e.g. LM Studio on the host) still applies. The embedding image is
**opt-in** through one of the override files:

```bash
# CPU (amd64 or arm64)
docker compose -f docker-compose.yml -f docker-compose.embed.yml up -d

# NVIDIA GPU (amd64, CUDA >= 12.2)
docker compose -f docker-compose.yml -f docker-compose.embed-gpu.yml up -d
```

Both override files add an `embed` service and set the hub's
`EMBEDDING_API_BASE_URL` to `http://embed/v1`. The container is reachable from
the host on `${EMBEDDING_PORT:-8080}` (gateway port 80 inside the container).

### Suggested `.env` presets

Both models produce 1024-dimensional vectors, so `LUCENE_VECTOR_DIMENSION=1024`
stays correct. Choose the default model and its prompt/thresholds:

| Setting | mxbai-embed-large-v1 (default) | bge-m3 |
|---|---|---|
| `EMBEDDING_MODEL_NAME` | `mxbai-embed-large-v1` | `bge-m3` |
| Query prefix (`PRJXP_EMBEDDING_QUERYPROMPT` / per-project `embeddingQueryPrompt`) | `Represent this sentence for searching relevant passages: ` | `""` (explicitly empty — no prefix) |
| `PRJXP_MCP_VECTOR_START_SCORE` | `0.95` | `0.70` |
| `PRJXP_MCP_VECTOR_MIN_SCORE` | `0.80` | `0.55` |

> The threshold ladder is **host-global**, not per project. If projects use
> different models at the same time, pick a ladder that works for the lower
> scoring model or keep all projects on the same embedding model.
>
> Changing a project's embedding model requires a full reindex: the hub blocks
> searches when the configured model differs from `index-meta-<project>.json`.

## Standalone usage

```bash
docker run --rm -p 8080:80 ghcr.io/carstenspraener/prjxp-embed:v0.11.0-cpu

# NVIDIA GPU:
docker run --rm --gpus all -p 8080:80 ghcr.io/carstenspraener/prjxp-embed:v0.11.0-cuda
```

Smoke test:

```bash
# List active models (wait until health is "ok" — first model load takes a while)
curl -s http://localhost:8080/health
curl -s http://localhost:8080/v1/models

# Embed with either canonical ID or alias
curl -s http://localhost:8080/v1/embeddings \
  -H 'Content-Type: application/json' \
  -d '{"model":"bge-m3","input":"hello world"}' | python3 -m json.tool | head

curl -s http://localhost:8080/v1/embeddings \
  -H 'Content-Type: application/json' \
  -d '{"model":"mixedbread-ai/mxbai-embed-large-v1","input":["a","b"]}'
```

## Configuration

| Environment variable | Default | Description |
|---|---|---|
| `EMBEDDING_MODELS` | `bge-m3,mxbai-embed-large-v1` | Comma-separated active models (canonical IDs or aliases). Only listed models are started and listed/routeable. Set a single model to save memory, e.g. `EMBEDDING_MODELS=bge-m3`. |
| `EMBEDDING_MAX_BATCH_TOKENS` | `2048` (CPU) / `4096` (CUDA) | Passed to TEI as `--max-batch-tokens` per model. Lower it if memory is tight; raise it on strong hardware for throughput. |
| `EMBEDDING_MAX_CLIENT_BATCH_SIZE` | `32` | Passed to TEI as `--max-client-batch-size` (max inputs per request). |
| `EMBEDDING_TOKENIZATION_WORKERS` | `1` | Passed to TEI as `--tokenization-workers` per model. Each worker parses its own tokenizer copy — TEI's default (one per CPU core) costs gigabytes of RAM with bge-m3's large tokenizer. Raise only for high request concurrency. |
| `EMBEDDING_DTYPE` | unset (TEI default: `float32` on CPU, `float16` on CUDA) | Optional TEI `--dtype` override (`float32` / `float16`). On CPU `float16` lowers RAM to ~2.5 GB for both models at some precision/speed trade-off. |
| `GATEWAY_LISTEN` | `:80` | Listen address of the gateway inside the container. |
| `RAYON_NUM_THREADS` | `8` (inherited from the TEI base image) | CPU thread count per TEI process; set to e.g. the number of available cores divided between the active models. |
| `EMBEDDING_PORT` *(Compose only)* | `8080` | Host port mapped to the gateway's port 80. |

Memory expectations (both models active):

- **CPU:** ~4 GB RAM (float32 weights: bge-m3 ~2.3 GB + mxbai ~1.3 GB, plus runtime overhead; with `EMBEDDING_DTYPE=float16` ~2.5 GB).
- **CUDA:** ~3–4 GB VRAM (float16 weights ~1.8 GB plus activations/buffers).

If a container exits at startup, `docker logs <container>` shows the failing
model; e.g. on a small GPU reduce `EMBEDDING_MODELS` to one model or lower
`EMBEDDING_MAX_BATCH_TOKENS`. On Docker Desktop the VM memory limit must be at
least 8 GB for both CPU models.

## Building locally

The build downloads the pinned weights once (needs network access to Hugging
Face) and bakes them into the final image. At build time `bge-m3`'s PyTorch
weights are converted to `model.safetensors` (and the `.bin` removed) so TEI
loads them memory-mapped without a RAM spike. Code stages run on the build
platform; the final stage only copies files, so arm64 images build without QEMU.

```bash
# CPU on amd64
docker build -f docker/embeddings/Dockerfile \
  --build-arg TEI_IMAGE=ghcr.io/huggingface/text-embeddings-inference:cpu-1.10 \
  -t prjxp-embed:local-cpu .

# CPU on Apple Silicon / arm64
docker build -f docker/embeddings/Dockerfile \
  --build-arg TEI_IMAGE=ghcr.io/huggingface/text-embeddings-inference:cpu-arm64-1.10 \
  -t prjxp-embed:local-cpu .

# NVIDIA CUDA (amd64)
docker build -f docker/embeddings/Dockerfile \
  --build-arg TEI_IMAGE=ghcr.io/huggingface/text-embeddings-inference:cuda-1.10 \
  --build-arg EMBEDDING_VARIANT=cuda \
  -t prjxp-embed:local-cuda .
```

The publishing workflow is `.github/workflows/docker-embed.yml`.
