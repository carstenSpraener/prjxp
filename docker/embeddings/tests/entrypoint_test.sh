#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ENTRYPOINT="${SCRIPT_DIR}/../entrypoint.sh"
TMP_DIR="$(mktemp -d)"
IMAGE_NAME="prjxp-embed-entrypoint-test:$$"
CONTAINER_NAME="prjxp-embed-entrypoint-test-$$"

cleanup() {
  docker rm -f "${CONTAINER_NAME}" >/dev/null 2>&1 || true
  docker image rm -f "${IMAGE_NAME}" >/dev/null 2>&1 || true
  rm -rf "${TMP_DIR}"
}
trap cleanup EXIT

cp "${ENTRYPOINT}" "${TMP_DIR}/entrypoint.sh"

cat >"${TMP_DIR}/Dockerfile" <<'EOF'
FROM alpine:3.21
RUN apk add --no-cache bash
COPY entrypoint.sh /usr/local/bin/prjxp-embed-entrypoint
COPY cuda-entrypoint.sh /entrypoint.sh
COPY router /usr/local/bin/text-embeddings-router-80
COPY gateway /usr/local/bin/prjxp-embed-gateway
RUN mkdir -p /models/bge-m3 \
    && touch /models/bge-m3/config.json \
    && chmod 0755 /usr/local/bin/prjxp-embed-entrypoint \
        /entrypoint.sh \
        /usr/local/bin/text-embeddings-router-80 \
        /usr/local/bin/prjxp-embed-gateway
ENV EMBEDDING_MODELS=bge-m3 \
    PRJXP_EMBEDDING_VARIANT=cuda \
    GATEWAY_LISTEN=:80
ENTRYPOINT ["/usr/local/bin/prjxp-embed-entrypoint"]
EOF

# The CUDA base image has no WorkingDir and copies this wrapper to /entrypoint.sh.
# It selects one of the compute-capability-specific router binaries.
cat >"${TMP_DIR}/cuda-entrypoint.sh" <<'EOF'
#!/usr/bin/env bash
set -e
echo "MOCK-CUDA-WRAPPER: $*" >&2
exec /usr/local/bin/text-embeddings-router-80 "$@"
EOF

cat >"${TMP_DIR}/router" <<'EOF'
#!/usr/bin/env bash
echo "MOCK-ROUTER: $*" >&2
trap 'exit 0' TERM INT
while true; do
  sleep 1
done
EOF

cat >"${TMP_DIR}/gateway" <<'EOF'
#!/usr/bin/env bash
echo "MOCK-GATEWAY: $*" >&2
trap 'exit 0' TERM INT
while true; do
  sleep 1
done
EOF

docker build -q -t "${IMAGE_NAME}" -f "${TMP_DIR}/Dockerfile" "${TMP_DIR}" >/dev/null
docker run -d --name "${CONTAINER_NAME}" "${IMAGE_NAME}" >/dev/null

status="running"
logs=""
for _ in {1..20}; do
  status="$(docker inspect -f '{{.State.Status}}' "${CONTAINER_NAME}")"
  logs="$(docker logs "${CONTAINER_NAME}" 2>&1)"
  if [[ "${status}" != "running" ]]; then
    break
  fi
  if grep -q 'MOCK-CUDA-WRAPPER' <<<"${logs}" && grep -q 'MOCK-ROUTER' <<<"${logs}"; then
    echo "PASS: CUDA wrapper started the router and the container stayed running"
    exit 0
  fi
  sleep 0.5
done

exit_code="$(docker inspect -f '{{.State.ExitCode}}' "${CONTAINER_NAME}")"
echo "${logs}" >&2
if [[ "${status}" != "running" ]]; then
  echo "FAIL: container status=${status}, exitCode=${exit_code}" >&2
else
  echo "FAIL: CUDA wrapper did not start the compute-capability router" >&2
fi
exit 1
