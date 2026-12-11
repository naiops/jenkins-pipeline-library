#!/bin/sh
set -eu

MODE="${NAIOPS_SCAN_MODE:-fs}"
TARGET="${NAIOPS_SCAN_TARGET:-.}"
SEVERITY="${NAIOPS_SCAN_SEVERITY:-HIGH,CRITICAL}"
IGNORE_UNFIXED="${NAIOPS_SCAN_IGNORE_UNFIXED:-true}"
FAIL_ON_VIOLATION="${NAIOPS_SCAN_FAIL_ON_VIOLATION:-true}"
REPORT_FILE="${NAIOPS_SCAN_REPORT_FILE:-trivy-report.json}"

case "$MODE" in
  fs|image|config) ;;
  *)
    echo "不支持的 Trivy 扫描模式: $MODE" >&2
    exit 2
    ;;
esac

EXIT_CODE=0
if [ "$FAIL_ON_VIOLATION" = "true" ]; then
  EXIT_CODE=1
fi

set -- "$MODE" --severity "$SEVERITY" --exit-code "$EXIT_CODE" --format json --output "$REPORT_FILE"
if [ "$IGNORE_UNFIXED" = "true" ]; then
  set -- "$@" --ignore-unfixed
fi
set -- "$@" "$TARGET"

exec trivy "$@"
