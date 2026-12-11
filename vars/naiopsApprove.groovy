import io.naiops.config.ConfigValidator
import io.naiops.observability.Logger

// Production human approval gate with timeout and optional submitter access control.
def call(Map options = [:]) {
    Logger log = new Logger(this, 'naiops-approve')
    String environment = (options.environment ?: 'prod').toString().trim()
    String service = (options.service ?: env?.JOB_NAME ?: 'app').toString().trim()
    boolean autoApprove = options.autoApprove == true

    if (autoApprove) {
        log.info("环境 ${environment} 已开启 autoApprove，自动放行 ${service}")
        return [approved: true, approver: 'auto', environment: environment, autoApproved: true]
    }

    int timeoutMins = ConfigValidator.validatePositiveInt(options.timeoutMinutes, 30, 1440, 'timeoutMinutes')
    String submitter = options.submitter?.toString()?.trim() ?: ''
    String message = (options.message ?: "确认将 ${service} 晋级发布到 ${environment} 环境？").toString()

    log.info("等待人工审批（环境=${environment}，超时=${timeoutMins}分钟${submitter ? '，审批人=' + submitter : ''}）")

    def approver = null
    timeout(time: timeoutMins, unit: 'MINUTES') {
        Map inputArgs = [
            message           : message,
            ok                : (options.ok ?: '确认发布').toString(),
            submitterParameter: 'NAIOPS_APPROVER'
        ]
        if (submitter) {
            inputArgs.submitter = submitter
        }
        approver = input(inputArgs)
    }

    String resolvedApprover = (approver instanceof Map ? approver.NAIOPS_APPROVER : approver)?.toString() ?: 'unknown'
    log.info("审批已通过（环境=${environment}，审批人=${resolvedApprover}）")
    return [approved: true, approver: resolvedApprover, environment: environment, autoApproved: false]
}
