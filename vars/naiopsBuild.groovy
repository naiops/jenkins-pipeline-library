// Run in the checked-out application directory, on a Unix agent.
def call(String tool) {
    if (!(tool in ['maven', 'gradle', 'npm', 'yarn'])) {
        error '构建类型必须为 maven、gradle、npm 或 yarn'
    }
    withEnv(["NAIOPS_BUILD_TOOL=${tool}"]) {
        sh label: "验证并构建 ${tool}", script: libraryResource('io/naiops/build.sh')
    }
}
