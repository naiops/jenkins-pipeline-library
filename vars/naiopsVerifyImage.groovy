import io.naiops.config.ConfigValidator
import io.naiops.config.ReleasePolicy

// Check a registry digest and optionally confirm the current digest of the tag.
def call(Map options) {
    String repository = (options.repository ?: '').toString().trim()
    String tag = (options.tag ?: '').toString().trim()
    String digest = (options.digest ?: '').toString().trim()
    if (!ConfigValidator.isImageDigest(digest)) {
        error 'Registry 镜像摘要必须为 sha256:<64位十六进制>'
    }
    if (ReleasePolicy.imageRepository(repository) != repository ||
        (tag && !(tag ==~ /[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}/))) {
        error '镜像仓库或标签格式无效'
    }
    withEnv([
        "NAIOPS_IMAGE_REPOSITORY=${repository}",
        "NAIOPS_IMAGE_DIGEST=${digest}",
        "NAIOPS_IMAGE_REF=${tag ? "${repository}:${tag}" : ''}"
    ]) {
        sh label: '核对 Registry 镜像摘要', script: libraryResource('io/naiops/scripts/verify-image.sh')
    }
}
