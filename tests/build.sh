#!/bin/sh
set -eu
script=$(cd "$(dirname "$0")/../resources/io/naiops" && pwd)/build.sh
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
cd "$tmp"
mkdir bin
export PATH="$tmp/bin:$PATH"
cat > bin/tool <<'MOCK'
#!/bin/sh
name=${0##*/}
echo "$name $*" >> calls
if [ "$*" = '--version' ]; then echo "${YARN_VERSION:-4.0.0}"; fi
if [ "$*" = "${FAIL_ON:-__never__}" ]; then exit 17; fi
MOCK
chmod +x bin/tool
for tool in npm yarn mvn go; do ln -s tool "bin/$tool"; done
check() {
  : > calls
  NAIOPS_BUILD_TOOL=$1 sh "$script"
  printf '%s\n' "$2" > expected
  diff expected calls
}
check npm 'npm ci
npm test
npm run build'
check maven 'mvn -B clean verify'
ln -s bin/tool mvnw
check maven 'mvnw -B clean verify'
ln -s bin/tool gradlew
check gradle 'gradlew --no-daemon clean build'
check go 'go test ./...
go build ./...'
if NAIOPS_BUILD_TOOL=yarn sh "$script"; then exit 1; fi
touch yarn.lock
check yarn 'yarn --version
yarn install --immutable
yarn run test
yarn run build'
YARN_VERSION=1.22.0 check yarn 'yarn --version
yarn install --frozen-lockfile
yarn run test
yarn run build'
: > calls
rc=0
FAIL_ON=test NAIOPS_BUILD_TOOL=npm sh "$script" || rc=$?
test "$rc" = 17
test "$(tail -1 calls)" = 'npm test'
if NAIOPS_BUILD_TOOL=other sh "$script"; then exit 1; fi
echo '构建策略测试通过'
