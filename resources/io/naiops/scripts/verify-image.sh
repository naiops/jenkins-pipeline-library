#!/bin/sh
set -eu

REPOSITORY="${NAIOPS_IMAGE_REPOSITORY:?缺少镜像仓库}"
EXPECTED="${NAIOPS_IMAGE_DIGEST:?缺少预期镜像摘要}"
TAGGED_REF="${NAIOPS_IMAGE_REF:-}"

if [ -n "$TAGGED_REF" ]; then
  tagged_digest=$(crane digest "$TAGGED_REF")
  if [ "$tagged_digest" != "$EXPECTED" ]; then
    echo "Registry 标签摘要与构建摘要不一致: $TAGGED_REF" >&2
    exit 3
  fi
fi

immutable_digest=$(crane digest "$REPOSITORY@$EXPECTED")
if [ "$immutable_digest" != "$EXPECTED" ]; then
  echo "Registry 不可变引用摘要与预期不一致: $REPOSITORY@$EXPECTED" >&2
  exit 3
fi
