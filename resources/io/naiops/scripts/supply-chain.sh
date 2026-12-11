#!/bin/sh
set -eu

ACTION="${NAIOPS_SC_ACTION:-sbom}"
IMAGE_REF="${NAIOPS_IMAGE_REF:-}"
IMAGE_DIGEST="${NAIOPS_IMAGE_DIGEST:-}"
SBOM_FORMAT="${NAIOPS_SBOM_FORMAT:-cyclonedx-json}"
SBOM_FILE="${NAIOPS_SBOM_FILE:-sbom.cdx.json}"
COSIGN_KEY="${NAIOPS_COSIGN_KEY:-}"

if [ -z "$IMAGE_REF" ] || [ -z "$IMAGE_DIGEST" ]; then
  echo '供应链步骤需要 NAIOPS_IMAGE_REF 和 NAIOPS_IMAGE_DIGEST' >&2
  exit 2
fi

IMMUTABLE_REF="${IMAGE_REF}@${IMAGE_DIGEST}"

case "$ACTION" in
  sbom)
    exec syft "$IMMUTABLE_REF" -o "${SBOM_FORMAT}=${SBOM_FILE}"
    ;;
  sign)
    if [ -n "$COSIGN_KEY" ]; then
      exec cosign sign --yes --key "$COSIGN_KEY" "$IMMUTABLE_REF"
    fi
    exec cosign sign --yes "$IMMUTABLE_REF"
    ;;
  verify)
    if [ -n "$COSIGN_KEY" ]; then
      exec cosign verify --key "$COSIGN_KEY" "$IMMUTABLE_REF"
    fi
    exec cosign verify "$IMMUTABLE_REF"
    ;;
  *)
    echo "不支持的供应链动作: $ACTION（仅支持 sbom、sign、verify）" >&2
    exit 2
    ;;
esac
