#!/bin/sh
set -eu
case "$NAIOPS_BUILD_TOOL" in
  maven)
    if [ -x ./mvnw ]; then exec ./mvnw -B clean verify; fi
    exec mvn -B clean verify
    ;;
  gradle) exec ./gradlew --no-daemon clean build ;;
  npm)
    npm ci
    npm test
    exec npm run build
    ;;
  yarn)
    test -f yarn.lock || { echo '缺少 yarn.lock' >&2; exit 1; }
    case "$(yarn --version)" in
      1.*) yarn install --frozen-lockfile ;;
      *) yarn install --immutable ;;
    esac
    yarn run test
    exec yarn run build
    ;;
  go)
    go test ./...
    exec go build ./...
    ;;
  *) echo '未知构建类型' >&2; exit 2 ;;
esac
