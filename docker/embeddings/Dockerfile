# syntax=docker/dockerfile:1

# Convenience image: one OpenAI-compatible embedding endpoint serving bge-m3
# and mxbai-embed-large-v1 from one container.
#
# Build arguments:
#   TEI_IMAGE          Hugging Face TEI base image (cpu-1.10 / cpu-arm64-1.10 / cuda-1.10)
#   EMBEDDING_VARIANT  cpu (default) or cuda; controls runtime defaults only
#
# All build stages that execute code run on $BUILDPLATFORM. The final stage
# only copies files, so arm64 images build without QEMU.

ARG TEI_IMAGE=ghcr.io/huggingface/text-embeddings-inference:cpu-1.10
ARG EMBEDDING_VARIANT=cpu

# ---------------------------------------------------------------------------
# Stage 1: download pinned model snapshots (architecture-independent)
# ---------------------------------------------------------------------------
FROM --platform=$BUILDPLATFORM python:3.12-slim AS model-builder

RUN pip install --no-cache-dir "huggingface_hub==0.27.1" "safetensors==0.5.3" "numpy==2.1.3" \
    && pip install --no-cache-dir "torch==2.5.1" --index-url https://download.pytorch.org/whl/cpu

COPY docker/embeddings/download_models.py /tmp/download_models.py
RUN python /tmp/download_models.py /models

# ---------------------------------------------------------------------------
# Stage 2: static gateway binary, cross-compiled for the target architecture
# ---------------------------------------------------------------------------
FROM --platform=$BUILDPLATFORM golang:1.24-alpine AS gateway-builder

ARG TARGETOS=linux
ARG TARGETARCH

WORKDIR /src
COPY docker/embeddings/gateway/go.mod ./
COPY docker/embeddings/gateway/main.go ./
RUN CGO_ENABLED=0 GOOS=${TARGETOS} GOARCH=${TARGETARCH} \
    go build -trimpath -ldflags="-s -w" -o /out/prjxp-embed-gateway .

# ---------------------------------------------------------------------------
# Stage 3: runtime image based on the upstream TEI image
# ---------------------------------------------------------------------------
FROM ${TEI_IMAGE}

ARG EMBEDDING_VARIANT
ENV PRJXP_EMBEDDING_VARIANT=${EMBEDDING_VARIANT}
# The models live in /models; never fall back to downloading from the Hub.
ENV HF_HUB_OFFLINE=1
ENV GATEWAY_LISTEN=:80

COPY --from=model-builder /models /models
COPY --from=gateway-builder /out/prjxp-embed-gateway /usr/local/bin/prjxp-embed-gateway
COPY --chmod=0755 docker/embeddings/entrypoint.sh /usr/local/bin/prjxp-embed-entrypoint
# A checkout with core.autocrlf=true (Windows) would ship a CRLF shebang, and the
# container would die with "bad interpreter" before printing anything.
RUN sed -i 's/\r$//' /usr/local/bin/prjxp-embed-entrypoint
COPY --chmod=0644 docker/embeddings/README.md /usr/local/share/prjxp-embed/README.md

EXPOSE 80

ENTRYPOINT ["/usr/local/bin/prjxp-embed-entrypoint"]
CMD []
