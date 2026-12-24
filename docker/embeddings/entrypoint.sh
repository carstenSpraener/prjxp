#!/usr/bin/env bash
# Starts one TEI instance per active model and then the OpenAI-compatible
# gateway on port 80. Both models are baked into /models; no downloads happen
# at runtime.
set -Eeuo pipefail

declare -A PORTS=(
  [bge-m3]=8080
  [mxbai-embed-large-v1]=8081
)

normalize_model() {
  case "${1,,}" in
    bge-m3|baai/bge-m3) echo "bge-m3" ;;
    mxbai-embed-large-v1|mxbai-embed-large|mixedbread-ai/mxbai-embed-large-v1) echo "mxbai-embed-large-v1" ;;
    *) return 1 ;;
  esac
}

# Resolve EMBEDDING_MODELS to canonical keys (empty = both).
ACTIVE_MODELS=()
if [[ -z "${EMBEDDING_MODELS:-}" ]]; then
  ACTIVE_MODELS=(bge-m3 mxbai-embed-large-v1)
else
  IFS=',' read -ra REQUESTED <<< "${EMBEDDING_MODELS}"
  declare -A SEEN=()
  for raw in "${REQUESTED[@]}"; do
    name="${raw//[[:space:]]/}"
    [[ -z "${name}" ]] && continue
    if ! key="$(normalize_model "${name}")"; then
      echo "prjxp-embed: unknown model '${name}' in EMBEDDING_MODELS (known: bge-m3, mxbai-embed-large-v1)" >&2
      exit 1
    fi
    if [[ -z "${SEEN[${key}]:-}" ]]; then
      SEEN[${key}]=1
      ACTIVE_MODELS+=("${key}")
    fi
  done
  if [[ ${#ACTIVE_MODELS[@]} -eq 0 ]]; then
    echo "prjxp-embed: EMBEDDING_MODELS did not name any model" >&2
    exit 1
  fi
fi

VARIANT="${PRJXP_EMBEDDING_VARIANT:-cpu}"
if [[ "${VARIANT}" == "cuda" ]]; then
  DEFAULT_MAX_BATCH_TOKENS=4096
else
  DEFAULT_MAX_BATCH_TOKENS=2048
fi
MAX_BATCH_TOKENS="${EMBEDDING_MAX_BATCH_TOKENS:-${DEFAULT_MAX_BATCH_TOKENS}}"
MAX_CLIENT_BATCH_SIZE="${EMBEDDING_MAX_CLIENT_BATCH_SIZE:-32}"
# Each TEI worker parses its own tokenizer copy; bge-m3's tokenizer is large
# (~17 MB JSON) so the upstream default (one per CPU core) wastes gigabytes of
# RAM. One worker is plenty for embedding workloads.
TOKENIZATION_WORKERS="${EMBEDDING_TOKENIZATION_WORKERS:-1}"

# The upstream CUDA image has no WorkingDir and copies its router wrapper to
# /entrypoint.sh (runtime mounts, nvidia-smi check, compute-capability router
# selection and CUDA compatibility LD_LIBRARY_PATH). Also accept
# /usr/src/entrypoint.sh for images with a different working directory. Reuse
# that wrapper per TEI process; CPU images call the router binary directly.
TEI_CMD=(/usr/local/bin/text-embeddings-router)
if [[ "${VARIANT}" == "cuda" ]]; then
  if [[ -x /entrypoint.sh ]]; then
    TEI_CMD=(/entrypoint.sh)
  elif [[ -x /usr/src/entrypoint.sh ]]; then
    TEI_CMD=(/usr/src/entrypoint.sh)
  fi
fi

PIDS=()

cleanup() {
  local status=$?
  trap - TERM INT EXIT
  for pid in "${PIDS[@]}"; do
    kill -TERM "${pid}" 2>/dev/null || true
  done
  wait 2>/dev/null || true
  exit "${status}"
}
trap 'cleanup' TERM INT

for key in "${ACTIVE_MODELS[@]}"; do
  port="${PORTS[${key}]}"
  model_dir="/models/${key}"
  if [[ ! -f "${model_dir}/config.json" ]]; then
    echo "prjxp-embed: baked model files for '${key}' not found in ${model_dir}" >&2
    exit 1
  fi

  args=(
    --model-id "${model_dir}"
    --served-model-name "${key}"
    --hostname 127.0.0.1
    --port "${port}"
    --max-batch-tokens "${MAX_BATCH_TOKENS}"
    --max-client-batch-size "${MAX_CLIENT_BATCH_SIZE}"
    --tokenization-workers "${TOKENIZATION_WORKERS}"
  )
  if [[ -n "${EMBEDDING_DTYPE:-}" ]]; then
    args+=(--dtype "${EMBEDDING_DTYPE}")
  fi

  echo "prjxp-embed: starting TEI '${key}' on 127.0.0.1:${port} (batch tokens ${MAX_BATCH_TOKENS})" >&2
  "${TEI_CMD[@]}" "${args[@]}" &
  PIDS+=("$!")
done

echo "prjxp-embed: starting gateway on ${GATEWAY_LISTEN:-:80}" >&2
/usr/local/bin/prjxp-embed-gateway &
PIDS+=("$!")

# Exit as soon as any child (a TEI process or the gateway) stops, so the
# container is restarted instead of serving partial functionality.
set +e
wait -n "${PIDS[@]}"
status=$?
set -e
echo "prjxp-embed: child process exited (status ${status}); stopping container" >&2
if [[ ${status} -eq 0 ]]; then
  status=1
fi
trap - TERM INT
for pid in "${PIDS[@]}"; do
  kill -TERM "${pid}" 2>/dev/null || true
done
wait 2>/dev/null || true
exit "${status}"
