import io.naiops.config.ConfigValidator
import io.naiops.config.ReleasePolicy
import io.naiops.observability.Logger

// Generate SBOM (Syft) and/or sign container image (Cosign) against an immutable image digest.
def call(Map options) {
    Logger log = new Logger(this, 'naiops-supply-chain')
    String imageRef = options?.imageRef?.toString()?.trim()
    if (!imageRef) {
        error '供应链步骤必须指定 imageRef'
    }

    String imageDigest
    try {
        imageDigest = ConfigValidator.validateImageDigest(options?.imageDigest)
    } catch (IllegalArgumentException e) {
        error e.message
    }

    boolean sbomEnabled = options.sbomEnabled != false
    boolean signEnabled = options.signEnabled == true
    String sbomFormat = (options.sbomFormat ?: 'cyclonedx-json').toString().trim()
    String sbomFile = (options.sbomFile ?: 'sbom.cdx.json').toString().trim()
    String repository = ReleasePolicy.imageRepository(imageRef)
    String cosignKey = ''
    if (signEnabled) {
        Map policy = options.releasePolicy as Map
        ReleasePolicy.authorizeBranch(policy, ReleasePolicy.sourceBranch(env.BRANCH_NAME, env.GIT_BRANCH ?: options.sourceBranch),
            env.CHANGE_ID, env.TAG_NAME)
        cosignKey = ReleasePolicy.authorizeSigning(policy, repository, options.cosignKey)
    }
    naiopsVerifyImage(repository: repository, digest: imageDigest)

    String generatedSbom = ''
    if (sbomEnabled) {
        log.info("生成镜像 SBOM (${sbomFormat}): ${imageRef}@${imageDigest}")
        withEnv([
            'NAIOPS_SC_ACTION=sbom',
            "NAIOPS_IMAGE_REF=${repository}",
            "NAIOPS_IMAGE_DIGEST=${imageDigest}",
            "NAIOPS_SBOM_FORMAT=${sbomFormat}",
            "NAIOPS_SBOM_FILE=${sbomFile}"
        ]) {
            sh label: "生成 SBOM (${sbomFormat})", script: libraryResource('io/naiops/scripts/supply-chain.sh')
        }
        if (options.archiveSbom != false && fileExists(sbomFile)) {
            archiveArtifacts artifacts: sbomFile, fingerprint: true, allowEmptyArchive: false
        }
        generatedSbom = sbomFile
    }

    boolean signed = false
    if (signEnabled) {
        log.info("使用 Cosign 对不可变镜像签名: ${imageRef}@${imageDigest}")
        List<String> signEnv = [
            'NAIOPS_SC_ACTION=sign',
            "NAIOPS_IMAGE_REF=${repository}",
            "NAIOPS_IMAGE_DIGEST=${imageDigest}",
            "NAIOPS_COSIGN_KEY=${cosignKey}"
        ]
        withEnv(signEnv) {
            sh label: 'Cosign 镜像签名', script: libraryResource('io/naiops/scripts/supply-chain.sh')
        }
        signed = true
    }

    return [sbomFile: generatedSbom, signed: signed, imageDigest: imageDigest]
}
