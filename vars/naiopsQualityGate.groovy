import io.naiops.config.ConfigValidator
import io.naiops.observability.Logger

// Run Trivy vulnerability scan (fs/image/config) and optional SonarQube quality gate.
def call(Map options = [:]) {
    Logger log = new Logger(this, 'naiops-quality')
    String mode = (options.mode ?: 'fs').toString().trim().toLowerCase()
    if (!(mode in ['fs', 'image', 'config'])) {
        error "不支持的安全扫描模式: ${mode}（仅支持 fs、image、config）"
    }

    String target = (options.target ?: '.').toString().trim()
    if (!target) {
        error '安全扫描目标 target 不能为空'
    }

    String severity
    try {
        severity = ConfigValidator.validateSeverities(options.severity)
    } catch (IllegalArgumentException e) {
        error e.message
    }

    boolean ignoreUnfixed = options.ignoreUnfixed != false
    boolean failOnViolation = options.failOnViolation != false
    String reportFile = ConfigValidator.validateArtifactPattern(options.reportFile ?: 'trivy-report.json')
    if (reportFile.contains(',') || reportFile.contains('*') || reportFile.contains('?')) {
        error 'Trivy reportFile 必须为单个报告路径'
    }
    int scanStatus = 0

    log.info("执行 Trivy ${mode} 扫描，目标=${target}，阻断级别=${severity}")

    withEnv([
        "NAIOPS_SCAN_MODE=${mode}",
        "NAIOPS_SCAN_TARGET=${target}",
        "NAIOPS_SCAN_SEVERITY=${severity}",
        "NAIOPS_SCAN_IGNORE_UNFIXED=${ignoreUnfixed}",
        "NAIOPS_SCAN_FAIL_ON_VIOLATION=${failOnViolation}",
        "NAIOPS_SCAN_REPORT_FILE=${reportFile}"
    ]) {
        scanStatus = sh(
            label: "安全门禁扫描 (${mode})",
            script: libraryResource('io/naiops/scripts/scan-trivy.sh'),
            returnStatus: true
        )
    }

    if (options.archiveReport != false && fileExists(reportFile)) {
        try {
            archiveArtifacts artifacts: reportFile, fingerprint: true, allowEmptyArchive: true
        } catch (Exception archiveFailure) {
            if (scanStatus == 0 || archiveFailure instanceof InterruptedException) {
                throw archiveFailure
            }
            log.warn("Trivy 报告归档失败：${archiveFailure.message}")
        }
    }

    if (scanStatus != 0) {
        error "Trivy ${mode} 扫描失败，退出码 ${scanStatus}"
    }

    if (options.sonarEnabled == true) {
        int sonarTimeout = ConfigValidator.validatePositiveInt(options.sonarTimeoutMinutes, 10, 60, 'sonarTimeoutMinutes')
        log.info("等待 SonarQube 质量门禁结果（超时 ${sonarTimeout} 分钟）")
        timeout(time: sonarTimeout, unit: 'MINUTES') {
            def qg = waitForQualityGate()
            if (qg?.status != 'OK') {
                error "SonarQube 质量门禁未通过，状态: ${qg?.status ?: 'UNKNOWN'}"
            }
        }
    }

    return [passed: true, mode: mode, severity: severity, reportFile: reportFile]
}
