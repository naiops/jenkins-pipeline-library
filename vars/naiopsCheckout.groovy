// Return the exact revision selected by this Job's SCM configuration.
def call() {
    def checkoutResult = checkout(scm)
    def revision = checkoutResult.GIT_COMMIT
    if (!(revision instanceof String) || !(revision ==~ /[0-9a-f]{40}/)) {
        error 'SCM 未返回 AIOps 支持的完整 Git SHA-1'
    }
    return revision
}
