import io.naiops.config.ConfigValidator

// Return the exact revision selected by this Job's SCM configuration.
// Backward compatible: naiopsCheckout() returns 40-char SHA-1 String.
// Extended usage: naiopsCheckout(returnMetadata: true, retryCount: 2, timeoutMinutes: 10)
def call(Map options = [:]) {
    int retries = ConfigValidator.validatePositiveInt(options.retryCount, 1, 5, 'retryCount')
    int timeoutMins = ConfigValidator.validatePositiveInt(options.timeoutMinutes, 10, 60, 'timeoutMinutes')
    boolean returnMetadata = options.returnMetadata == true

    def doCheckout = {
        def checkoutResult = checkout(scm)
        def revision = checkoutResult?.GIT_COMMIT
        if (!(revision instanceof String) || !(revision ==~ /[0-9a-f]{40}/)) {
            error 'SCM 未返回 AIOps 支持的完整 Git SHA-1'
        }
        if (returnMetadata) {
            return [
                revision: revision,
                branch  : (checkoutResult?.GIT_BRANCH ?: '').toString(),
                url     : (checkoutResult?.GIT_URL ?: '').toString()
            ]
        }
        return revision
    }

    if (retries > 1) {
        def result = null
        timeout(time: timeoutMins, unit: 'MINUTES') {
            retry(retries) {
                result = doCheckout()
            }
        }
        return result
    }
    if (options.containsKey('timeoutMinutes')) {
        def result = null
        timeout(time: timeoutMins, unit: 'MINUTES') {
            result = doCheckout()
        }
        return result
    }
    return doCheckout()
}
