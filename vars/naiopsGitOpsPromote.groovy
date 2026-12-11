import io.naiops.config.ConfigValidator
import io.naiops.config.ReleasePolicy
import io.naiops.context.BuildContext
import io.naiops.observability.Logger

// Promote verified image digest and source revision to a GitOps repository for Argo CD sync.
def call(Map options) {
    Logger log = new Logger(this, 'naiops-gitops')
    String repoUrl = options?.repoUrl?.toString()?.trim()
    String filePath = options?.filePath?.toString()?.trim()
    String service = (options?.service ?: 'app').toString().trim()
    String branch = (options?.branch ?: 'main').toString().trim()
    boolean dryRun = options?.dryRun == true
    String imageRepository = options?.imageRepository?.toString()?.trim()
    String environment = (options?.environment ?: 'default').toString()

    if (!repoUrl || !filePath) {
        error 'GitOps 晋级必须指定 repoUrl 和 filePath'
    }
    if (!(filePath ==~ /[A-Za-z0-9_.-]+(?:\/[A-Za-z0-9_.-]+)*/) || filePath.tokenize('/').any { it in ['.', '..'] }) {
        error 'GitOps filePath 必须为仓库内的相对文件路径'
    }

    String revision
    String imageDigest
    int retries
    try {
        revision = ConfigValidator.validateSha1(options?.revision, 'revision')
        imageDigest = ConfigValidator.validateImageDigest(options?.imageDigest)
        retries = ConfigValidator.validatePositiveInt(options?.retryCount, 2, 5, 'retryCount')
    } catch (IllegalArgumentException e) {
        error e.message
    }

    Map policy = options.releasePolicy as Map
    String sourceBranch = ReleasePolicy.sourceBranch(env.BRANCH_NAME, env.GIT_BRANCH ?: options.sourceBranch)
    String rejection = ReleasePolicy.branchRejection(policy, sourceBranch, env.CHANGE_ID, env.TAG_NAME)
    if (rejection) {
        error rejection
    }
    Map decision = ReleasePolicy.gitOpsDecision(policy, [
        repoUrl: repoUrl, branch: branch, filePath: filePath, imageRepository: imageRepository,
        credentialsId: options.credentialsId, dryRun: dryRun, requireApproval: options.requireApproval
    ])
    if (decision.rejection) {
        error decision.rejection
    }
    Map target = decision.target

    Map approval = [:]
    if (!dryRun || options.requireApproval == true) {
        approval = naiopsApprove(service: service, environment: environment, submitter: target.submitter,
            timeoutMinutes: options.approvalTimeoutMinutes ?: 30)
        if (options.context instanceof BuildContext) {
            options.context.recordApproval(environment, approval.approver as String, approval.autoApproved == true)
        }
    }
    naiopsVerifyImage(repository: imageRepository, digest: imageDigest)

    List<String> envVars = [
        "NAIOPS_GITOPS_REPO_URL=${repoUrl}",
        "NAIOPS_GITOPS_BRANCH=${branch}",
        "NAIOPS_GITOPS_FILE_PATH=${filePath}",
        "NAIOPS_IMAGE_DIGEST=${imageDigest}",
        "NAIOPS_SOURCE_REVISION=${revision}",
        "NAIOPS_SERVICE_NAME=${service}",
        "NAIOPS_GITOPS_DRY_RUN=${dryRun}"
    ]

    log.info("晋级 ${service} 到 GitOps (${branch}:${filePath})，digest=${imageDigest}")

    def executePromote = {
        retry(retries) {
            withEnv(envVars) {
                sh label: "GitOps 晋级 ${service}", script: libraryResource('io/naiops/scripts/gitops-update.sh')
            }
        }
    }

    if (target.credentialsId?.toString()?.trim()) {
        withCredentials([usernamePassword(
            credentialsId: target.credentialsId.toString().trim(),
            usernameVariable: 'GIT_USERNAME',
            passwordVariable: 'GIT_PASSWORD'
        )]) {
            executePromote()
        }
    } else {
        withEnv(['GIT_USERNAME=', 'GIT_PASSWORD=']) {
            executePromote()
        }
    }

    return [promoted: true, branch: branch, filePath: filePath, imageDigest: imageDigest, dryRun: dryRun, approval: approval]
}
