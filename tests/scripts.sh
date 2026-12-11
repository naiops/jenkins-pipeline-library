#!/bin/sh
set -eu

SCRIPT_DIR=$(cd "$(dirname "$0")/../resources/io/naiops/scripts" && pwd)
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT

mkdir -p "$TMP/bin"
export PATH="$TMP/bin:$PATH"

# --- 1. Test scan-trivy.sh ---
cat > "$TMP/bin/trivy" <<'MOCK'
#!/bin/sh
echo "trivy $*" >> "$TRIVY_LOG"
exit "${TRIVY_RC:-0}"
MOCK
chmod +x "$TMP/bin/trivy"

export TRIVY_LOG="$TMP/trivy.log"
: > "$TRIVY_LOG"
NAIOPS_SCAN_MODE=fs NAIOPS_SCAN_TARGET=. NAIOPS_SCAN_SEVERITY=HIGH,CRITICAL \
  NAIOPS_SCAN_IGNORE_UNFIXED=true NAIOPS_SCAN_FAIL_ON_VIOLATION=true \
  NAIOPS_SCAN_REPORT_FILE=out.json sh "$SCRIPT_DIR/scan-trivy.sh"
grep -q '^trivy fs --severity HIGH,CRITICAL --exit-code 1 --format json --output out.json --ignore-unfixed \.$' "$TRIVY_LOG"

: > "$TRIVY_LOG"
NAIOPS_SCAN_MODE=image NAIOPS_SCAN_TARGET=app:1 NAIOPS_SCAN_IGNORE_UNFIXED=false \
  NAIOPS_SCAN_FAIL_ON_VIOLATION=false sh "$SCRIPT_DIR/scan-trivy.sh"
grep -q '^trivy image --severity HIGH,CRITICAL --exit-code 0 --format json --output trivy-report.json app:1$' "$TRIVY_LOG"

if NAIOPS_SCAN_MODE=invalid sh "$SCRIPT_DIR/scan-trivy.sh" 2>/dev/null; then
  echo 'scan-trivy.sh 应拒绝无效模式' >&2
  exit 1
fi
echo 'scan-trivy.sh 测试通过'

# --- 2. Test image-build.sh ---
FAKE_DIGEST="sha256:0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
cat > "$TMP/bin/docker" <<MOCK
#!/bin/sh
echo "docker \$*" >> "$TMP/docker.log"
if [ "\$1" = "push" ]; then
  echo "abc123: digest: ${FAKE_DIGEST} size: 123"
elif [ "\$1" = "image" ] && [ "\$2" = "inspect" ]; then
  echo "${FAKE_DIGEST}"
elif [ "\$1" = "buildx" ]; then
  for arg in "\$@"; do
    if [ "\${prev:-}" = "--iidfile" ]; then
      printf '%s\n' "${FAKE_DIGEST}" > "\$arg"
    fi
    if [ "\${prev:-}" = "--metadata-file" ]; then
      printf '{"containerimage.digest":"%s"}\n' "${FAKE_DIGEST}" > "\$arg"
    fi
    prev="\$arg"
  done
fi
MOCK
chmod +x "$TMP/bin/docker"

: > "$TMP/docker.log"
NAIOPS_IMAGE_BUILDER=docker NAIOPS_IMAGE_REF=harbor.local/naiops/app:abc123 \
  NAIOPS_IMAGE_PUSH=true NAIOPS_DIGEST_FILE="$TMP/docker.digest" \
  sh "$SCRIPT_DIR/image-build.sh"
test "$(cat "$TMP/docker.digest")" = "$FAKE_DIGEST"
grep -q '^docker push harbor.local/naiops/app:abc123$' "$TMP/docker.log"

: > "$TMP/docker.log"
NAIOPS_IMAGE_BUILDER=buildkit NAIOPS_IMAGE_REF=harbor.local/naiops/app:abc123 \
  NAIOPS_IMAGE_PUSH=true NAIOPS_DIGEST_FILE="$TMP/buildkit.digest" \
  sh "$SCRIPT_DIR/image-build.sh"
test "$(cat "$TMP/buildkit.digest")" = "$FAKE_DIGEST"

cat > "$TMP/bin/crane" <<'MOCK'
#!/bin/sh
set -eu
test "$1" = digest
printf '%s\n' "$2" >> "$CRANE_LOG"
case "$2" in
  *@*) printf '%s\n' "${IMMUTABLE_LOOKUP_DIGEST:-$EXPECTED_TEST_DIGEST}" ;;
  *) printf '%s\n' "${TAG_LOOKUP_DIGEST:-$EXPECTED_TEST_DIGEST}" ;;
esac
MOCK
chmod +x "$TMP/bin/crane"
(
export CRANE_LOG="$TMP/crane.log"
export EXPECTED_TEST_DIGEST="$FAKE_DIGEST"
export NAIOPS_IMAGE_REPOSITORY="harbor.local/naiops/app"
export NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST"
NAIOPS_IMAGE_REF=harbor.local/naiops/app:abc123 sh "$SCRIPT_DIR/verify-image.sh"
grep -Fxq "harbor.local/naiops/app@$FAKE_DIGEST" "$CRANE_LOG"
if TAG_LOOKUP_DIGEST=mismatch NAIOPS_IMAGE_REF=harbor.local/naiops/app:abc123 sh "$SCRIPT_DIR/verify-image.sh" 2>/dev/null; then
  echo '应拒绝 Registry 的标签摘要不一致' >&2
  exit 1
fi
if IMMUTABLE_LOOKUP_DIGEST=mismatch sh "$SCRIPT_DIR/verify-image.sh" 2>/dev/null; then
  echo '应拒绝 Registry 的不可变摘要不一致' >&2
  exit 1
fi
)

if NAIOPS_IMAGE_BUILDER=docker sh "$SCRIPT_DIR/image-build.sh" 2>/dev/null; then
  echo 'image-build.sh 应拒绝缺少 NAIOPS_IMAGE_REF' >&2
  exit 1
fi
if NAIOPS_IMAGE_BUILDER=podman NAIOPS_IMAGE_REF=a:b sh "$SCRIPT_DIR/image-build.sh" 2>/dev/null; then
  echo 'image-build.sh 应拒绝未知构建器' >&2
  exit 1
fi
echo 'image-build.sh 测试通过'

# --- 3. Test gitops-update.sh against a real local bare Git repo ---
BARE_REPO="$TMP/gitops-remote.git"
SEED_REPO="$TMP/gitops-seed"
git init --bare -b main "$BARE_REPO" >/dev/null 2>&1
git clone "$BARE_REPO" "$SEED_REPO" >/dev/null 2>&1
mkdir -p "$SEED_REPO/apps/order-api/prod"
cat > "$SEED_REPO/apps/order-api/prod/values.yaml" <<'YAML'
image:
  repository: harbor.local/naiops/order-api
  digest: "sha256:0000000000000000000000000000000000000000000000000000000000000000"
  revision: "0000000000000000000000000000000000000000"
YAML
(
  cd "$SEED_REPO"
  git config user.name test
  git config user.email test@localhost
  git add .
  git commit -m "init" >/dev/null
  git push origin main >/dev/null 2>&1
)

NEW_REV="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
GIT_USERNAME=bot GIT_PASSWORD=test-pass \
  NAIOPS_GITOPS_REPO_URL="$BARE_REPO" \
  NAIOPS_GITOPS_BRANCH=main \
  NAIOPS_GITOPS_FILE_PATH=apps/order-api/prod/values.yaml \
  NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST" \
  NAIOPS_SOURCE_REVISION="$NEW_REV" \
  NAIOPS_SERVICE_NAME=order-api \
  sh "$SCRIPT_DIR/gitops-update.sh"

# Verify commit was pushed and values.yaml updated
VERIFY_REPO="$TMP/gitops-verify"
git clone --branch main "$BARE_REPO" "$VERIFY_REPO" >/dev/null 2>&1
grep -q "digest: \"${FAKE_DIGEST}\"" "$VERIFY_REPO/apps/order-api/prod/values.yaml"
grep -q "revision: \"${NEW_REV}\"" "$VERIFY_REPO/apps/order-api/prod/values.yaml"
COMMIT_COUNT_1=$(git -C "$VERIFY_REPO" rev-list --count HEAD)
test "$COMMIT_COUNT_1" = "2"

# Idempotency check: running again with same digest/revision must NOT create a new commit
NAIOPS_GITOPS_REPO_URL="$BARE_REPO" \
  NAIOPS_GITOPS_BRANCH=main \
  NAIOPS_GITOPS_FILE_PATH=apps/order-api/prod/values.yaml \
  NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST" \
  NAIOPS_SOURCE_REVISION="$NEW_REV" \
  NAIOPS_SERVICE_NAME=order-api \
  sh "$SCRIPT_DIR/gitops-update.sh"
git -C "$VERIFY_REPO" pull --ff-only >/dev/null 2>&1
COMMIT_COUNT_2=$(git -C "$VERIFY_REPO" rev-list --count HEAD)
test "$COMMIT_COUNT_2" = "2"

# Dry-run check: new digest should NOT push to remote
DIGEST_2="sha256:fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210"
NAIOPS_GITOPS_REPO_URL="$BARE_REPO" \
  NAIOPS_GITOPS_BRANCH=main \
  NAIOPS_GITOPS_FILE_PATH=apps/order-api/prod/values.yaml \
  NAIOPS_IMAGE_DIGEST="$DIGEST_2" \
  NAIOPS_SOURCE_REVISION="$NEW_REV" \
  NAIOPS_SERVICE_NAME=order-api \
  NAIOPS_GITOPS_DRY_RUN=true \
  sh "$SCRIPT_DIR/gitops-update.sh"
git -C "$VERIFY_REPO" pull --ff-only >/dev/null 2>&1
COMMIT_COUNT_3=$(git -C "$VERIFY_REPO" rev-list --count HEAD)
test "$COMMIT_COUNT_3" = "2"

# Missing file check
if NAIOPS_GITOPS_REPO_URL="$BARE_REPO" \
  NAIOPS_GITOPS_BRANCH=main \
  NAIOPS_GITOPS_FILE_PATH=apps/missing/values.yaml \
  NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST" \
  NAIOPS_SOURCE_REVISION="$NEW_REV" \
  sh "$SCRIPT_DIR/gitops-update.sh" 2>/dev/null; then
  echo 'gitops-update.sh 应拒绝不存在的文件' >&2
  exit 1
fi
echo 'gitops-update.sh 测试通过'

# --- 4. Test supply-chain.sh ---
cat > "$TMP/bin/syft" <<MOCK
#!/bin/sh
echo "syft \$*" >> "$TMP/sc.log"
printf '{"bomFormat":"CycloneDX"}\n' > "$TMP/sbom.cdx.json"
MOCK
cat > "$TMP/bin/cosign" <<MOCK
#!/bin/sh
echo "cosign \$*" >> "$TMP/sc.log"
MOCK
chmod +x "$TMP/bin/syft" "$TMP/bin/cosign"

: > "$TMP/sc.log"
NAIOPS_SC_ACTION=sbom \
  NAIOPS_IMAGE_REF=harbor.local/naiops/app:abc123 \
  NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST" \
  NAIOPS_SBOM_FILE="$TMP/sbom.cdx.json" \
  sh "$SCRIPT_DIR/supply-chain.sh"
grep -q "^syft harbor.local/naiops/app:abc123@${FAKE_DIGEST} -o cyclonedx-json=" "$TMP/sc.log"

: > "$TMP/sc.log"
NAIOPS_SC_ACTION=sign \
  NAIOPS_IMAGE_REF=harbor.local/naiops/app:abc123 \
  NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST" \
  NAIOPS_COSIGN_KEY=cosign.key \
  sh "$SCRIPT_DIR/supply-chain.sh"
grep -q "^cosign sign --yes --key cosign.key harbor.local/naiops/app:abc123@${FAKE_DIGEST}$" "$TMP/sc.log"

if NAIOPS_SC_ACTION=invalid NAIOPS_IMAGE_REF=a:b NAIOPS_IMAGE_DIGEST="$FAKE_DIGEST" sh "$SCRIPT_DIR/supply-chain.sh" 2>/dev/null; then
  echo 'supply-chain.sh 应拒绝未知动作' >&2
  exit 1
fi
if NAIOPS_SC_ACTION=sbom NAIOPS_IMAGE_REF=a:b sh "$SCRIPT_DIR/supply-chain.sh" 2>/dev/null; then
  echo 'supply-chain.sh 应拒绝缺少摘要' >&2
  exit 1
fi
echo 'supply-chain.sh 测试通过'
