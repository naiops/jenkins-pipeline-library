#!/bin/sh
set -eu

BUILDER="${NAIOPS_IMAGE_BUILDER:-kaniko}"
IMAGE_REF="${NAIOPS_IMAGE_REF:-}"
DOCKERFILE="${NAIOPS_DOCKERFILE:-Dockerfile}"
CONTEXT="${NAIOPS_BUILD_CONTEXT:-.}"
PUSH="${NAIOPS_IMAGE_PUSH:-true}"
DIGEST_FILE="${NAIOPS_DIGEST_FILE:-image.digest}"

if [ -z "$IMAGE_REF" ]; then
  echo '缺少 NAIOPS_IMAGE_REF' >&2
  exit 2
fi

# Write the result only after this invocation has produced and validated a fresh digest.
WORKDIR=$(mktemp -d)
trap 'rm -rf "$WORKDIR"' EXIT

case "$BUILDER" in
  kaniko)
    set -- --context="$CONTEXT" --dockerfile="$DOCKERFILE" --digest-file="$WORKDIR/digest"
    if [ "$PUSH" = "true" ]; then
      set -- "$@" --destination="$IMAGE_REF"
    else
      set -- "$@" --no-push
    fi
    /kaniko/executor "$@"
    DIGEST=$(cat "$WORKDIR/digest")
    ;;
  docker)
    docker build -f "$DOCKERFILE" -t "$IMAGE_REF" "$CONTEXT"
    if [ "$PUSH" = "true" ]; then
      docker push "$IMAGE_REF" > "$WORKDIR/push.log"
      cat "$WORKDIR/push.log"
      DIGEST=$(awk '/ digest: sha256:[0-9a-f]+ size: [0-9]+/ {print $3}' "$WORKDIR/push.log")
    else
      DIGEST=$(docker image inspect --format='{{.Id}}' "$IMAGE_REF")
    fi
    ;;
  buildkit)
    if [ "$PUSH" = "true" ]; then
      command -v jq >/dev/null
      docker buildx build -f "$DOCKERFILE" -t "$IMAGE_REF" --push --metadata-file "$WORKDIR/metadata.json" "$CONTEXT"
      DIGEST=$(jq -er '."containerimage.digest"' "$WORKDIR/metadata.json")
    else
      docker buildx build -f "$DOCKERFILE" -t "$IMAGE_REF" --iidfile "$WORKDIR/digest" "$CONTEXT"
      DIGEST=$(cat "$WORKDIR/digest")
    fi
    ;;
  *)
    echo "未知镜像构建器: $BUILDER" >&2
    exit 2
    ;;
esac

if [ "${#DIGEST}" -ne 71 ] || ! printf '%s\n' "$DIGEST" | grep -Eq '^sha256:[0-9a-f]{64}$'; then
  echo '未能获取构建镜像的有效 sha256 摘要' >&2
  exit 3
fi
printf '%s\n' "$DIGEST" > "$DIGEST_FILE"
