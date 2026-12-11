#!/bin/sh
set -eu

REPO_URL="${NAIOPS_GITOPS_REPO_URL:-}"
BRANCH="${NAIOPS_GITOPS_BRANCH:-main}"
FILE_PATH="${NAIOPS_GITOPS_FILE_PATH:-}"
IMAGE_DIGEST="${NAIOPS_IMAGE_DIGEST:-}"
SOURCE_REVISION="${NAIOPS_SOURCE_REVISION:-}"
SERVICE_NAME="${NAIOPS_SERVICE_NAME:-app}"
DRY_RUN="${NAIOPS_GITOPS_DRY_RUN:-false}"
GIT_AUTHOR_NAME="${NAIOPS_GIT_AUTHOR_NAME:-naiops-ci}"
GIT_AUTHOR_EMAIL="${NAIOPS_GIT_AUTHOR_EMAIL:-naiops-ci@localhost}"

if [ -z "$REPO_URL" ] || [ -z "$FILE_PATH" ] || [ -z "$IMAGE_DIGEST" ] || [ -z "$SOURCE_REVISION" ]; then
  echo '缺少 GitOps 晋级必需参数' >&2
  exit 2
fi

WORKDIR=$(mktemp -d)
trap 'rm -rf "$WORKDIR"' EXIT

# Support HTTPS credentials securely via GIT_ASKPASS without embedding secrets into URLs or logs.
if [ -n "${GIT_USERNAME:-}" ] && [ -n "${GIT_PASSWORD:-}" ]; then
  ASKPASS_SCRIPT="$WORKDIR/askpass.sh"
  cat > "$ASKPASS_SCRIPT" <<'EOF'
#!/bin/sh
case "$1" in
  *Username*|*username*) printf '%s\n' "$GIT_USERNAME" ;;
  *) printf '%s\n' "$GIT_PASSWORD" ;;
esac
EOF
  chmod 700 "$ASKPASS_SCRIPT"
  export GIT_ASKPASS="$ASKPASS_SCRIPT"
  export GIT_TERMINAL_PROMPT=0
fi

git clone --depth 1 --branch "$BRANCH" "$REPO_URL" "$WORKDIR/repo"
REPO_ROOT=$(cd "$WORKDIR/repo" && pwd -P)
TARGET="$REPO_ROOT/$FILE_PATH"

if [ ! -f "$TARGET" ] || [ -L "$TARGET" ]; then
  echo "GitOps 目标文件不存在: $FILE_PATH" >&2
  exit 3
fi

TARGET_DIR=$(cd "$(dirname "$TARGET")" && pwd -P)
case "$TARGET_DIR" in
  "$REPO_ROOT"|"$REPO_ROOT"/*) ;;
  *) echo 'GitOps 目标必须位于克隆的仓库内' >&2; exit 3 ;;
esac

# Update digest and revision fields cleanly using awk (POSIX compatible, no sed delimiter traps).
TMP_FILE="$WORKDIR/updated.yaml"
awk -v digest="$IMAGE_DIGEST" -v rev="$SOURCE_REVISION" '
  /^[[:space:]]*digest:[[:space:]]*/ {
    match($0, /^[[:space:]]*/)
    indent = substr($0, RSTART, RLENGTH)
    print indent "digest: \"" digest "\""
    updated_digest = 1
    next
  }
  /^[[:space:]]*revision:[[:space:]]*/ {
    match($0, /^[[:space:]]*/)
    indent = substr($0, RSTART, RLENGTH)
    print indent "revision: \"" rev "\""
    next
  }
  { print }
  END {
    if (!updated_digest) {
      exit 4
    }
  }
' "$TARGET" > "$TMP_FILE"
mv "$TMP_FILE" "$TARGET"

cd "$WORKDIR/repo"
git config user.name "$GIT_AUTHOR_NAME"
git config user.email "$GIT_AUTHOR_EMAIL"

if git diff --quiet -- "$FILE_PATH"; then
  echo 'GitOps 清单已是目标摘要，跳过提交'
  exit 0
fi

git add "$FILE_PATH"
git commit -m "chore(gitops): promote ${SERVICE_NAME} to ${SOURCE_REVISION} (${IMAGE_DIGEST})"

if [ "$DRY_RUN" = "true" ]; then
  echo 'GitOps dry-run 模式，已本地提交但不推送远端'
  exit 0
fi

git push origin "$BRANCH"
