import io.naiops.config.ConfigValidator
import io.naiops.context.BuildContext

// Keep revision.txt at the archive root for the AIOps build-revision reader.
// Optionally writes build-manifest.json when manifest: true or context is provided.
def call(Map options) {
    String revision
    String artifacts
    try {
        revision = ConfigValidator.validateSha1(options?.revision, 'revision')
        artifacts = ConfigValidator.validateArtifactPattern(options?.artifacts)
    } catch (IllegalArgumentException e) {
        error "归档参数校验失败: ${e.message}"
    }

    archiveArtifacts artifacts: artifacts, fingerprint: true, allowEmptyArchive: false
    writeFile file: 'revision.txt', text: revision + '\n', encoding: 'UTF-8'
    archiveArtifacts artifacts: 'revision.txt', fingerprint: true

    boolean writeManifest = options.manifest == true || options.context instanceof BuildContext
    if (writeManifest) {
        BuildContext ctx = (options.context instanceof BuildContext) ? (options.context as BuildContext) : new BuildContext()
        ctx.gitCommit = revision
        ctx.artifacts = artifacts
        if (options.service) {
            ctx.serviceName = options.service.toString()
        }
        if (options.imageRef) {
            ctx.imageRef = options.imageRef.toString()
        }
        if (options.imageDigest) {
            try {
                ctx.imageDigest = ConfigValidator.validateImageDigest(options.imageDigest)
            } catch (IllegalArgumentException e) {
                error e.message
            }
        }
        if (ctx.status == 'IN_PROGRESS') {
            ctx.status = 'SUCCESS'
        }
        writeFile file: 'build-manifest.json', text: ctx.toManifestJson(), encoding: 'UTF-8'
        archiveArtifacts artifacts: 'build-manifest.json', fingerprint: true
    }
}
