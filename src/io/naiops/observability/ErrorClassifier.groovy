package io.naiops.observability

import com.cloudbees.groovy.cps.NonCPS

/**
 * Classifies pipeline errors into stable AIOps categories for automated triage.
 */
class ErrorClassifier implements Serializable {

    private static final long serialVersionUID = 1L

    @NonCPS
    static String classify(Throwable throwable, String currentStage = '') {
        String msg = (throwable?.message ?: '').toLowerCase()
        String stage = (currentStage ?: '').toLowerCase()

        if (throwable?.class?.name?.contains('FlowInterruptedException') || msg.contains('timeout') || msg.contains('超时')) {
            return 'INFRA_TIMEOUT_ERROR'
        }
        if (msg.contains('配置') || msg.contains('必须为') || msg.contains('不能为空') || msg.contains('敏感文件') || msg.contains('禁止归档')) {
            return 'CONFIG_ERROR'
        }
        if (stage.contains('checkout') || stage.contains('检出') || msg.contains('scm') || msg.contains('git sha-1')) {
            return 'SCM_ERROR'
        }
        if (stage.contains('quality') || stage.contains('门禁') || stage.contains('scan') || msg.contains('trivy') || msg.contains('sonar') || msg.contains('漏洞')) {
            return 'QUALITY_GATE_ERROR'
        }
        if (stage.contains('image') || stage.contains('镜像') || msg.contains('kaniko') || msg.contains('docker') || msg.contains('digest')) {
            return 'IMAGE_BUILD_ERROR'
        }
        if (stage.contains('archive') || stage.contains('归档') || msg.contains('产物')) {
            return 'ARCHIVE_ERROR'
        }
        if (stage.contains('gitops') || stage.contains('晋级') || msg.contains('gitops')) {
            return 'GITOPS_ERROR'
        }
        if (stage.contains('build') || stage.contains('构建') || stage.contains('test') || stage.contains('测试')) {
            return 'BUILD_TEST_ERROR'
        }
        return 'UNKNOWN_ERROR'
    }
}
