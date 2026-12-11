import io.naiops.config.ConfigValidator
import io.naiops.config.ReleasePolicy
import io.naiops.observability.Logger

// Build and push OCI container image, returning validated [imageRef, imageDigest].
def call(Map options) {
    Logger log = new Logger(this, 'naiops-image')
    String repository = options?.repository?.toString()?.trim()
    if (!repository) {
        error '镜像构建必须指定 repository（如 harbor.local/naiops/order-api）'
    }

    String revision
    String builder
    try {
        revision = ConfigValidator.validateSha1(options?.revision, 'revision')
        builder = ConfigValidator.validateImageBuilder(options?.builder)
    } catch (IllegalArgumentException e) {
        error e.message
    }

    String tag = (options.tag ?: revision.substring(0, 12)).toString().trim()
    if (ReleasePolicy.imageRepository(repository) != repository || !(tag ==~ /[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}/)) {
        error '镜像仓库或标签格式无效'
    }
    String imageRef = "${repository}:${tag}"
    String dockerfile = (options.dockerfile ?: 'Dockerfile').toString().trim()
    String contextDir = (options.context ?: '.').toString().trim()
    boolean push = options.push != false
    if (push) {
        Map policy = options.releasePolicy as Map
        String branch = ReleasePolicy.sourceBranch(env.BRANCH_NAME, env.GIT_BRANCH ?: options.sourceBranch)
        String rejection = ReleasePolicy.branchRejection(policy, branch, env.CHANGE_ID, env.TAG_NAME) ?:
            ReleasePolicy.imageRejection(policy, repository)
        if (rejection) {
            error rejection
        }
    }
    String digestFile = ConfigValidator.validateArtifactPattern(options.digestFile ?: 'image.digest')
    int timeoutMins = ConfigValidator.validatePositiveInt(options.timeoutMinutes, 20, 120, 'timeoutMinutes')

    String validDigest
    log.info("使用 ${builder} 构建镜像 ${imageRef}（push=${push}）")

    timeout(time: timeoutMins, unit: 'MINUTES') {
        withEnv([
            "NAIOPS_IMAGE_BUILDER=${builder}",
            "NAIOPS_IMAGE_REF=${imageRef}",
            "NAIOPS_DOCKERFILE=${dockerfile}",
            "NAIOPS_BUILD_CONTEXT=${contextDir}",
            "NAIOPS_IMAGE_PUSH=${push}",
            "NAIOPS_DIGEST_FILE=${digestFile}"
        ]) {
            if (push) {
                sh label: '检查 Registry 摘要核验工具', script: '#!/bin/sh\ncommand -v crane >/dev/null'
            }
            sh label: "构建镜像 ${imageRef}", script: libraryResource('io/naiops/scripts/image-build.sh')
            if (!fileExists(digestFile)) {
                error "镜像构建完成但未生成摘要文件: ${digestFile}"
            }
            validDigest = ConfigValidator.validateImageDigest(readFile(file: digestFile, encoding: 'UTF-8'))
            if (push) {
                naiopsVerifyImage(repository: repository, tag: tag, digest: validDigest)
            }
        }
    }
    log.info("镜像构建完成: ${repository}@${validDigest}（Registry 核验=${push}）")
    return [imageRef: imageRef, imageDigest: validDigest, registryVerified: push]
}
