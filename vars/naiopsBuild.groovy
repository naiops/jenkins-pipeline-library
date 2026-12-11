import io.naiops.config.ConfigValidator
import io.naiops.observability.Logger

// Run test & build in the checked-out application directory, on a Unix agent.
// Backward compatible: naiopsBuild('npm')
// Extended usage: naiopsBuild(tool: 'maven', dir: 'services/api', timeoutMinutes: 20, env: ['FOO=bar'])
def call(String tool) {
    return call([tool: tool])
}

def call(Map options) {
    String tool
    try {
        tool = ConfigValidator.validateBuildTool(options?.tool)
    } catch (IllegalArgumentException e) {
        error e.message
    }

    String workDir = options.dir?.toString()?.trim()
    List<String> extraEnv = (options.env instanceof List) ? (options.env as List<String>) : []
    List<String> envVars = ["NAIOPS_BUILD_TOOL=${tool}"] + extraEnv
    String junitReports = options.containsKey('junitReports') && options.junitReports != null
        ? ConfigValidator.validateArtifactPattern(options.junitReports) : ''

    def runBuild = {
        Throwable buildFailure = null
        try {
            withEnv(envVars) {
                sh label: "验证并构建 ${tool}", script: libraryResource('io/naiops/build.sh')
            }
        } catch (Throwable err) {
            buildFailure = err
            throw err
        } finally {
            if (junitReports && !(buildFailure instanceof InterruptedException)) {
                try {
                    junit testResults: junitReports
                } catch (Exception reportFailure) {
                    if (buildFailure == null || reportFailure instanceof InterruptedException) {
                        throw reportFailure
                    }
                    new Logger(this, 'naiops-build').warn("JUnit 报告收集失败：${reportFailure.message}")
                }
            }
        }
    }

    def wrappedDir = {
        if (workDir && workDir != '.') {
            dir(workDir) {
                runBuild()
            }
        } else {
            runBuild()
        }
    }

    if (options.containsKey('timeoutMinutes')) {
        int timeoutMins = ConfigValidator.validatePositiveInt(options.timeoutMinutes, 25, 180, 'timeoutMinutes')
        timeout(time: timeoutMins, unit: 'MINUTES') {
            wrappedDir()
        }
    } else {
        wrappedDir()
    }
}
