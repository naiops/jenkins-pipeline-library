// Comprehensive unit & contract test suite for src/io/naiops/** and vars/*.groovy
// Supports running standalone via: groovy -cp src tests/steps.groovy

import groovy.json.JsonSlurper
import io.naiops.config.ConfigLoader
import io.naiops.config.ConfigValidator
import io.naiops.config.ReleasePolicy
import io.naiops.context.BuildContext
import io.naiops.notify.WebhookFormatter
import io.naiops.observability.ErrorClassifier
import io.naiops.observability.Logger

// --- 1. Unit tests for src/io/naiops/ ---
def sha = '1' * 40
def digest = 'sha256:' + ('a' * 64)
def registryRepo = 'harbor.local/naiops/order-api'
def gitOpsRepo = 'https://gitops.local/naiops/manifests.git'
def webhookUrl = 'https://aiops.internal/hook'
def policy = [
    branches: ['main'],
    imageRepositories: [registryRepo],
    signImages: true,
    webhookCredentials: [(webhookUrl): 'webhook-token'],
    gitopsTargets: [
        [repoUrl: gitOpsRepo, branch: 'main', filePath: 'apps/order-api/staging/values.yaml',
         imageRepository: registryRepo, credentialsId: 'gitops-cred-id'],
        [repoUrl: gitOpsRepo, branch: 'main', filePath: 'apps/order-api/prod/values.yaml',
         imageRepository: registryRepo, credentialsId: 'gitops-cred-id', submitter: 'release-managers']
    ]
]

assert ConfigValidator.validateSha1(sha) == sha
assert ConfigValidator.validateBuildTool('maven') == 'maven'
assert ConfigValidator.validateBuildTool('go') == 'go'
assert ConfigValidator.validateArtifactPattern('dist/**,target/*.jar') == 'dist/**,target/*.jar'
assert ConfigValidator.validateImageDigest(digest) == digest
assert ConfigValidator.validateImageBuilder('kaniko') == 'kaniko'
assert ConfigValidator.validateSeverities('high, critical') == 'HIGH,CRITICAL'

def expectIAE = { Closure block ->
    try {
        block()
        assert false : '预期抛出 IllegalArgumentException'
    } catch (IllegalArgumentException expected) {
        assert expected.message
    }
}

expectIAE { ConfigValidator.validateSha1('main') }
expectIAE { ConfigValidator.validateBuildTool('unknown') }
expectIAE { ConfigValidator.validateArtifactPattern('**/*') }
expectIAE { ConfigValidator.validateArtifactPattern('../secret.txt') }
expectIAE { ConfigValidator.validateArtifactPattern('config/.env.prod') }
expectIAE { ConfigValidator.validateArtifactPattern('certs/server.key') }
expectIAE { ConfigValidator.validateArtifactPattern('.git/**') }
expectIAE { ConfigValidator.validateImageDigest('sha256:1234') }
expectIAE { ConfigValidator.validateImageBuilder('podman') }
expectIAE { ConfigValidator.validateSeverities('SUPER_HIGH') }

// Deep merge & YAML parsing
Map merged = ConfigLoader.deepMerge(
    [build: [tool: 'npm', timeoutMinutes: 25], archive: [enabled: true, artifacts: 'dist/**']],
    [build: [tool: 'maven'], service: 'order-api']
)
assert merged.service == 'order-api'
assert merged.build.tool == 'maven'
assert merged.build.timeoutMinutes == 25
assert merged.archive.artifacts == 'dist/**'

// Logger secret redaction
String redacted = Logger.redact('curl -H "Authorization: Bearer abc123.def" https://bot:s3cr3t@git.local token=mySecret99')
assert !redacted.contains('abc123.def')
assert !redacted.contains('s3cr3t')
assert !redacted.contains('mySecret99')
assert redacted.contains('Bearer ***')

// ErrorClassifier
assert ErrorClassifier.classify(new IllegalArgumentException('禁止归档整个工作区'), '归档') == 'CONFIG_ERROR'
assert ErrorClassifier.classify(new RuntimeException('trivy 漏洞扫描失败'), '安全与质量门禁') == 'QUALITY_GATE_ERROR'
assert ErrorClassifier.classify(new RuntimeException('kaniko push failed'), '容器镜像构建') == 'IMAGE_BUILD_ERROR'
assert ErrorClassifier.classify(new RuntimeException('command timeout'), '测试与构建') == 'INFRA_TIMEOUT_ERROR'

// BuildContext manifest JSON
BuildContext ctx = new BuildContext(
    serviceName: 'order-api',
    gitCommit: sha,
    gitBranch: 'main',
    buildTool: 'maven',
    imageRef: 'harbor.local/naiops/order-api:111111111111',
    imageDigest: digest,
    qualityGatePassed: true,
    status: 'SUCCESS'
)
ctx.recordStageDuration('测试与构建', 1234L)
def parsedManifest = new JsonSlurper().parseText(ctx.toManifestJson())
assert parsedManifest.schemaVersion == '1.1'
assert parsedManifest.service == 'order-api'
assert parsedManifest.scm.revision == sha
assert parsedManifest.image.digest == digest
assert parsedManifest.qualityGate.passed == true

println 'src 核心层单元测试通过'

// --- 2. Contract tests for vars/*.groovy ---
def calls = []
def files = [:]
def logs = []
def lastEnv = []
def scmRef = new Object()

def binding = new Binding([
    scm: scmRef,
    env: [BRANCH_NAME: 'main', JOB_NAME: 'order-api', BUILD_NUMBER: '42', BUILD_URL: 'http://jenkins.local/job/order-api/42/', AIOPS_RELEASE_ID: 'rel-1001', AIOPS_TRACE_ID: 'trace-xyz'],
    currentBuild: [currentResult: 'SUCCESS'],
    echo: { String msg -> logs << msg },
    checkout: { target -> assert target.is(scmRef); [GIT_COMMIT: sha, GIT_BRANCH: 'origin/main', GIT_URL: 'git@git.local:naiops/order-api.git'] },
    error: { String message -> throw new IllegalArgumentException(message) },
    archiveArtifacts: { Map args -> calls << args },
    writeFile: { Map args -> files[args.file] = args.text },
    fileExists: { String path -> files.containsKey(path) },
    readFile: { Map args -> files[args.file] },
    timeout: { Map args, Closure body -> calls << "timeout:${args.time}".toString(); body() },
    retry: { int n, Closure body -> calls << "retry:${n}".toString(); body() },
    dir: { String d, Closure body -> calls << "dir:${d}".toString(); body() },
    usernamePassword: { Map args -> args },
    string: { Map args -> args },
    withCredentials: { List creds, Closure body -> calls << "creds:${creds[0].credentialsId}".toString(); body() },
    withEnv: { List values, Closure body -> lastEnv = values.collect { it.toString() }; body() },
    libraryResource: { String path -> new File('resources', path).text },
    waitForQualityGate: { -> [status: 'OK'] },
    sh: { Map args ->
        assert args.script.startsWith('#!/bin/sh')
        calls << args.label.toString()
        if (args.label.startsWith('构建镜像')) {
            files['image.digest'] = digest + '\n'
        }
        if (args.label.startsWith('安全门禁扫描')) {
            assert args.returnStatus == true
            files['trivy-report.json'] = '{"Results":[]}'
            return 0
        }
    }
])

def shell = new GroovyShell(this.class.classLoader, binding)
def checkoutStep = shell.parse(new File('vars/naiopsCheckout.groovy'))
def buildStep = shell.parse(new File('vars/naiopsBuild.groovy'))
def archiveStep = shell.parse(new File('vars/naiopsArchive.groovy'))
def qualityStep = shell.parse(new File('vars/naiopsQualityGate.groovy'))
def imageStep = shell.parse(new File('vars/naiopsImageBuild.groovy'))
def gitopsStep = shell.parse(new File('vars/naiopsGitOpsPromote.groovy'))
def notifyStep = shell.parse(new File('vars/naiopsNotify.groovy'))
def verifyImageStep = shell.parse(new File('vars/naiopsVerifyImage.groovy'))
binding.setVariable('naiopsVerifyImage', { Map opts -> verifyImageStep.call(opts) })

// v0.1.0 backward compatibility checks
assert checkoutStep.call() == sha
buildStep.call('npm')
assert lastEnv == ['NAIOPS_BUILD_TOOL=npm']
archiveStep.call(revision: sha, artifacts: 'dist/**')
assert calls == [
    '验证并构建 npm',
    [artifacts: 'dist/**', fingerprint: true, allowEmptyArchive: false],
    [artifacts: 'revision.txt', fingerprint: true]
]
assert files == ['revision.txt': sha + '\n']

// Extended checkout metadata + retry + timeout
calls.clear()
def meta = checkoutStep.call(returnMetadata: true, retryCount: 2, timeoutMinutes: 5)
assert meta.revision == sha
assert meta.branch == 'origin/main'
assert calls.contains('timeout:5')
assert calls.contains('retry:2')

// Extended build with dir + timeout + go
calls.clear()
buildStep.call(tool: 'go', dir: 'cmd/server', timeoutMinutes: 15, env: ['CGO_ENABLED=0'])
assert calls.contains('timeout:15')
assert calls.contains('dir:cmd/server')
assert calls.contains('验证并构建 go')
assert lastEnv.contains('CGO_ENABLED=0')

// Quality gate (Trivy + SonarQube)
calls.clear()
def qgRes = qualityStep.call(mode: 'fs', target: '.', severity: 'HIGH,CRITICAL', sonarEnabled: true)
assert qgRes.passed == true
assert calls.any { it instanceof Map && it.artifacts == 'trivy-report.json' }

// Image build & digest validation
calls.clear()
def imgRes = imageStep.call(repository: 'harbor.local/naiops/order-api', revision: sha, builder: 'kaniko', releasePolicy: policy)
assert imgRes.imageRef == "harbor.local/naiops/order-api:${sha.substring(0, 12)}"
assert imgRes.imageDigest == digest
assert imgRes.registryVerified
assert calls.contains('核对 Registry 镜像摘要')
assert !ReleasePolicy.isTrustedBranch(policy, ReleasePolicy.sourceBranch('origin/main', 'origin/main'), null, null)
assert ReleasePolicy.isTrustedBranch(policy, ReleasePolicy.sourceBranch(null, 'origin/main'), null, null)
calls.clear()
binding.getVariable('env').CHANGE_ID = '123'
expectIAE { imageStep.call(repository: registryRepo, revision: sha, releasePolicy: policy) }
assert calls.isEmpty()
binding.getVariable('env').remove('CHANGE_ID')
expectIAE { imageStep.call(repository: 'other.registry/naiops/order-api', revision: sha, releasePolicy: policy) }
assert calls.isEmpty()

// Archive with build-manifest.json
calls.clear()
files.clear()
archiveStep.call(revision: sha, artifacts: 'target/*.jar', service: 'order-api', imageRef: imgRes.imageRef, imageDigest: digest, manifest: true)
assert files.containsKey('revision.txt')
assert files.containsKey('build-manifest.json')
def archivedManifest = new JsonSlurper().parseText(files['build-manifest.json'])
assert archivedManifest.service == 'order-api'
assert archivedManifest.image.digest == digest

// GitOps promote with credentials & retry
calls.clear()
def promoteRes = gitopsStep.call(
    repoUrl: gitOpsRepo,
    imageRepository: registryRepo,
    releasePolicy: policy,
    branch: 'main',
    filePath: 'apps/order-api/prod/values.yaml',
    service: 'order-api',
    revision: sha,
    imageDigest: digest,
    credentialsId: 'gitops-cred-id',
    dryRun: true
)
assert promoteRes.promoted == true
assert calls.contains('creds:gitops-cred-id')
assert calls.contains('retry:2')
assert calls.indexOf('核对 Registry 镜像摘要') < calls.indexOf('creds:gitops-cred-id')
calls.clear()
expectIAE { gitopsStep.call(repoUrl: gitOpsRepo, branch: 'main', filePath: 'apps/order-api/prod/values.yaml',
    revision: sha, imageRepository: registryRepo, imageDigest: digest,
    credentialsId: 'another-credential', releasePolicy: policy, dryRun: true) }
assert calls.isEmpty()

// Notify (no webhook -> skip; with webhook -> send; failure with bestEffort -> warn without throwing)
def skipNotify = notifyStep.call(context: ctx)
assert skipNotify.sent == false
assert skipNotify.reason == 'no_webhook_url'

// WebhookFormatter multi-channel tests
def feishuJson = new JsonSlurper().parseText(WebhookFormatter.formatJson('feishu', ctx.toManifestMap()))
assert feishuJson.msg_type == 'text' && feishuJson.content.text.contains('order-api')
def dingJson = new JsonSlurper().parseText(WebhookFormatter.formatJson('dingtalk', ctx.toManifestMap()))
assert dingJson.msgtype == 'markdown' && dingJson.markdown.title.contains('order-api')
def slackJson = new JsonSlurper().parseText(WebhookFormatter.formatJson('slack', ctx.toManifestMap()))
assert slackJson.text.contains('order-api')
expectIAE { WebhookFormatter.validateFormat('wechat') }

// Single webhook with Bearer auth + multi-target fan-out
calls.clear()
def sentNotify = notifyStep.call(webhookUrl: webhookUrl, credentialsId: 'webhook-token', context: ctx, releasePolicy: policy)
assert sentNotify.sent == true
assert calls.contains('creds:webhook-token')
assert calls.contains('发送构建通知 (generic)')

calls.clear()
def fanout = notifyStep.call(
    context: ctx,
    releasePolicy: policy,
    targets: [
        [url: webhookUrl, format: 'generic', credentialsId: 'webhook-token'],
        [url: 'https://open.feishu.cn/open-apis/bot/v2/hook/demo', format: 'feishu'],
        [url: 'https://oapi.dingtalk.com/robot/send?access_token=demo', format: 'dingtalk']
    ]
)
assert fanout.sent == true && fanout.results.size() == 3
assert calls.contains('发送构建通知 (feishu)')
assert calls.contains('发送构建通知 (dingtalk)')
calls.clear()
expectIAE { notifyStep.call(webhookUrl: 'https://other.example.invalid/hook', credentialsId: 'webhook-token', releasePolicy: policy) }
assert calls.isEmpty()

// Folder/env fallback test in ConfigLoader
Map envFallbacks = ConfigLoader.buildEnvFallbacks([
    NAIOPS_REGISTRY: 'harbor.internal',
    NAIOPS_GITOPS_REPO_URL: 'https://git.internal/gitops.git',
    NAIOPS_AIOPS_WEBHOOK_URL: 'http://aiops.internal/hook'
])
assert envFallbacks.image.registry == 'harbor.internal'
assert envFallbacks.gitops.repoUrl == 'https://git.internal/gitops.git'
assert envFallbacks.notify.webhookUrl == 'http://aiops.internal/hook'

// Real YAML config loading (defaults/config.yaml + examples/pipeline.yaml) & validation
def fakeStepsForConfig = [
    libraryResource: { String path -> new File('resources', path).text },
    fileExists: { String path -> path == '.naiops/pipeline.yaml' },
    readFile: { Map args -> new File('examples/pipeline.yaml').text },
    env: new Expando(NAIOPS_REGISTRY: '', NAIOPS_GITOPS_REPO_URL: '',
        NAIOPS_AIOPS_WEBHOOK_URL: 'https://aiops.example.invalid/hook')
]
Map loadedCfg = new ConfigLoader(fakeStepsForConfig).load([build: [timeoutMinutes: 18]], '.naiops/pipeline.yaml')
ConfigValidator.validatePipelineConfig(loadedCfg)
assert loadedCfg.service == 'example-web'
assert loadedCfg.build.tool == 'npm'
assert loadedCfg.build.timeoutMinutes == 18
assert loadedCfg.checkout.retryCount == 2
assert loadedCfg.notify.webhookUrl == 'https://aiops.example.invalid/hook'

// --- 3. Test naiopsApprove & naiopsSupplyChain ---
def approveStep = shell.parse(new File('vars/naiopsApprove.groovy'))
def supplyChainStep = shell.parse(new File('vars/naiopsSupplyChain.groovy'))

binding.setVariable('input', { Map args ->
    calls << "input:${args.submitter ?: 'any'}".toString()
    return [NAIOPS_APPROVER: 'alice']
})

calls.clear()
def autoApp = approveStep.call(service: 'order-api', environment: 'dev', autoApprove: true)
assert autoApp.approved == true && autoApp.autoApproved == true && autoApp.approver == 'auto'

calls.clear()
def manualApp = approveStep.call(service: 'order-api', environment: 'prod', submitter: 'release-managers', timeoutMinutes: 20)
assert manualApp.approved == true && manualApp.approver == 'alice' && manualApp.autoApproved == false
assert calls.contains('timeout:20')
assert calls.contains('input:release-managers')

calls.clear()
files.clear()
def baseSh = binding.getVariable('sh')
binding.setVariable('sh', { Map args ->
    assert args.script.startsWith('#!/bin/sh')
    calls << args.label.toString()
    if (args.label.startsWith('生成 SBOM')) {
        files['sbom.cdx.json'] = '{"bomFormat":"CycloneDX"}'
    } else if (args.label.startsWith('构建镜像')) {
        files['image.digest'] = digest + '\n'
    } else if (args.label.startsWith('安全门禁扫描')) {
        files['trivy-report.json'] = '{"Results":[]}'
        return 0
    }
})
def scRes = supplyChainStep.call(imageRef: 'harbor.local/naiops/order-api:111111111111', imageDigest: digest, sbomEnabled: true, signEnabled: true, releasePolicy: policy)
assert scRes.sbomFile == 'sbom.cdx.json' && scRes.signed == true
assert calls.contains('生成 SBOM (cyclonedx-json)')
assert calls.contains('Cosign 镜像签名')
assert calls.any { it instanceof Map && it.artifacts == 'sbom.cdx.json' }
expectIAE { supplyChainStep.call(imageRef: '', imageDigest: digest) }
expectIAE { supplyChainStep.call(imageRef: 'app:1', imageDigest: 'bad') }

// --- 4. End-to-end execution of naiopsCiPipeline (Kubernetes mode + multi-env approval + supplyChain) ---
def pipelineStep = shell.parse(new File('vars/naiopsCiPipeline.groovy'))
def pipelineStages = []
def pipelineContainers = []

// Note: intentionally NOT binding 'timestamps' to verify zero dependency on Timestamper plugin.
binding.setVariable('POD_LABEL', 'naiops-k8s-pod')
binding.setVariable('podTemplate', { Map args, Closure body -> calls << 'podTemplate'; assert args.yaml.contains('kind: Pod'); body() })
binding.setVariable('node', { String lbl, Closure body -> calls << "node:${lbl}".toString(); body() })
binding.setVariable('deleteDir', { -> calls << 'deleteDir' })
binding.setVariable('stage', { String name, Closure body -> pipelineStages << name; body() })
binding.setVariable('container', { String name, Closure body -> pipelineContainers << name; body() })
binding.setVariable('naiopsCheckout', { Map opts = [:] -> checkoutStep.call(opts) })
binding.setVariable('naiopsBuild', { Map opts -> buildStep.call(opts) })
binding.setVariable('naiopsQualityGate', { Map opts -> qualityStep.call(opts) })
binding.setVariable('naiopsImageBuild', { Map opts -> imageStep.call(opts) })
binding.setVariable('naiopsSupplyChain', { Map opts -> supplyChainStep.call(opts) })
binding.setVariable('naiopsArchive', { Map opts -> archiveStep.call(opts) })
binding.setVariable('naiopsApprove', { Map opts -> approveStep.call(opts) })
binding.setVariable('naiopsGitOpsPromote', { Map opts -> gitopsStep.call(opts) })
binding.setVariable('naiopsNotify', { Map opts -> notifyStep.call(opts) })

calls.clear()
files.clear()
def e2eCtx = pipelineStep.call([
    agentMode  : 'kubernetes',
    releasePolicy: policy,
    service    : 'order-api',
    build      : [tool: 'maven', dir: '.', timeoutMinutes: 20],
    qualityGate: [enabled: true, mode: 'fs', target: '.', severity: 'HIGH,CRITICAL'],
    image      : [enabled: true, builder: 'kaniko', repository: 'harbor.local/naiops/order-api'],
    supplyChain: [enabled: true, sbomEnabled: true, signEnabled: true],
    archive    : [enabled: true, artifacts: 'target/*.jar', manifest: true],
    gitops     : [
        enabled        : true,
        repoUrl        : gitOpsRepo,
        credentialsId  : 'gitops-cred-id',
        allowedBranches: ['main'],
        environments   : [
            [name: 'staging', filePath: 'apps/order-api/staging/values.yaml', dryRun: true],
            [name: 'prod', filePath: 'apps/order-api/prod/values.yaml']
        ]
    ],
    notify     : [enabled: true, webhookUrl: webhookUrl, credentialsId: 'webhook-token', bestEffort: true]
])
assert e2eCtx.status == 'SUCCESS'
assert e2eCtx.deliveryId == 'order-api#42'
assert e2eCtx.releaseId == 'rel-1001'
assert e2eCtx.traceId == 'trace-xyz'
assert e2eCtx.sbomFile == 'sbom.cdx.json'
assert e2eCtx.imageSigned == true
assert e2eCtx.registryVerified == true
assert e2eCtx.approvals.size() == 1
assert e2eCtx.approvals[0].environment == 'prod' && e2eCtx.approvals[0].approver == 'alice'
assert calls.contains('podTemplate')
assert calls.contains('node:naiops-k8s-pod')
assert pipelineContainers == ['maven', 'trivy', 'kaniko']
assert pipelineStages == ['检出与配置校验', '测试与构建', '安全与质量门禁', '容器镜像构建', '供应链加固', '产物归档', 'GitOps 晋级']

def e2eManifest = new JsonSlurper().parseText(e2eCtx.toManifestJson())
assert e2eManifest.schemaVersion == '1.1'
assert e2eManifest.deliveryId == 'order-api#42'
assert e2eManifest.tracking.releaseId == 'rel-1001'
assert e2eManifest.tracking.traceId == 'trace-xyz'
assert e2eManifest.supplyChain.signed == true
assert e2eManifest.supplyChain.sbomFile == 'sbom.cdx.json'
assert e2eManifest.approvals[0].approver == 'alice'
assert e2eManifest.gitops.promotions*.environment == ['staging', 'prod']
assert e2eManifest.gitops.promotions[1].imageDigest == digest
assert new JsonSlurper().parseText(files['build-manifest.json']) == e2eManifest

// Change requests receive CI only even when business configuration enables release stages.
pipelineStages.clear()
calls.clear()
files.clear()
binding.getVariable('env').CHANGE_ID = '123'
pipelineStep.call([
    releasePolicy: policy,
    agentMode: 'label',
    service  : 'order-api',
    build    : [tool: 'npm'],
    image    : [enabled: true, repository: 'registry.example.invalid/example'],
    archive  : [enabled: false],
    gitops   : [enabled: true, repoUrl: 'git@gitops.local:naiops/manifests.git', filePath: 'values.yaml', allowedBranches: ['release']]
])
assert !pipelineStages.contains('GitOps 晋级')
assert !pipelineStages.contains('容器镜像构建')
assert calls.contains('验证并构建 npm')
binding.getVariable('env').remove('CHANGE_ID')
assert !files.containsKey('build-manifest.json')
binding.setVariable('sh', baseSh)

// Reject malformed release configs after checkout, before any build step runs.
calls.clear()
expectIAE { pipelineStep.call(service: 'order-api', image: [enabled: 'true']) }
expectIAE { pipelineStep.call(service: 'order-api', gitops: [enabled: true, repoUrl: 'https://example.invalid/gitops', filePath: 'values.yaml']) }
expectIAE { pipelineStep.call(service: 'order-api', image: [enabled: true, repository: 'example.invalid/app'],
    gitops: [enabled: true, repoUrl: 'https://example.invalid/gitops', environments: [[name: 'staging']]]) }
assert !calls.contains('验证并构建 npm')

// A failing build publishes the configured JUnit XML and keeps the original error.
calls.clear()
files.clear()
binding.setVariable('junit', { Map args -> calls << "junit:${args.testResults}".toString() })
binding.setVariable('sh', { Map args -> throw new IOException('Maven build failed') })
try {
    pipelineStep.call(service: 'order-api', build: [tool: 'maven', junitReports: 'target/surefire-reports/*.xml'])
    assert false
} catch (IOException expected) {
    assert expected.message == 'Maven build failed'
}
assert calls.contains('junit:target/surefire-reports/*.xml')
assert !files.containsKey('revision.txt')
assert new JsonSlurper().parseText(files['build-manifest.json']).build.status == 'FAILURE'

// An interrupted approval still leaves a receipt for earlier environment promotions.
calls.clear()
files.clear()
def priorInput = binding.getVariable('input')
binding.setVariable('input', { Map args -> throw new InterruptedException('approval aborted') })
binding.setVariable('sh', baseSh)
try {
    pipelineStep.call(service: 'order-api', releasePolicy: policy, image: [enabled: true, repository: registryRepo],
        gitops: [enabled: true, dryRun: true, repoUrl: gitOpsRepo, environments: [
            [name: 'staging', filePath: 'apps/order-api/staging/values.yaml'],
            [name: 'prod', filePath: 'apps/order-api/prod/values.yaml', requireApproval: true]
        ]])
    assert false
} catch (InterruptedException expected) {
    assert expected.message == 'approval aborted'
}
def interruptedManifest = new JsonSlurper().parseText(files['build-manifest.json'])
assert interruptedManifest.build.status == 'ABORTED'
assert interruptedManifest.gitops.promotions*.environment == ['staging']
assert interruptedManifest.gitops.promotions[0].dryRun == true
binding.setVariable('input', priorInput)

// JUnit can mark a successful command UNSTABLE. Delivery steps must then be skipped.
calls.clear()
files.clear()
pipelineStages.clear()
binding.setVariable('junit', { Map args -> binding.getVariable('currentBuild').currentResult = 'UNSTABLE' })
pipelineStep.call(service: 'order-api', build: [tool: 'maven', junitReports: 'target/surefire-reports/*.xml'],
    releasePolicy: policy, image: [enabled: true, repository: registryRepo])
assert !pipelineStages.contains('容器镜像构建')
assert new JsonSlurper().parseText(files['build-manifest.json']).build.status == 'UNSTABLE'
binding.getVariable('currentBuild').currentResult = 'SUCCESS'

// manifest:false controls only the final manifest, leaving the source SHA artifact intact.
files.clear()
pipelineStep.call(service: 'order-api', archive: [manifest: false])
assert files['revision.txt'] == sha + '\n'
assert !files.containsKey('build-manifest.json')

// Notify failure handling: bestEffort=true swallows error, bestEffort=false throws
def origSh = binding.getVariable('sh')
binding.setVariable('sh', { Map args -> throw new IOException('webhook 503') })
def softFail = notifyStep.call(webhookUrl: 'http://aiops.internal/hook', context: ctx, bestEffort: true)
assert softFail.sent == false
assert softFail.error.contains('503')
expectIAE { notifyStep.call(webhookUrl: 'http://aiops.internal/hook', context: ctx, bestEffort: false) }

// QualityGate SonarQube failure blocks pipeline
binding.setVariable('sh', origSh)
binding.setVariable('waitForQualityGate', { -> [status: 'ERROR'] })
expectIAE { qualityStep.call(mode: 'fs', target: '.', sonarEnabled: true) }
binding.setVariable('waitForQualityGate', { -> [status: 'OK'] })

calls.clear()
binding.setVariable('sh', { Map args ->
    assert args.returnStatus == true
    files['trivy-report.json'] = '{"Results":[]}'
    return 1
})
expectIAE { qualityStep.call(mode: 'fs', target: '.') }
assert calls.any { it instanceof Map && it.artifacts == 'trivy-report.json' }

// ImageBuild missing digest file or invalid digest fails fast
binding.setVariable('sh', { Map args -> /* simulate missing digest file */ })
files.clear()
expectIAE { imageStep.call(repository: 'harbor.local/naiops/order-api', revision: sha, builder: 'kaniko', push: false) }
files['image.digest'] = 'not-a-digest\n'
expectIAE { imageStep.call(repository: 'harbor.local/naiops/order-api', revision: sha, builder: 'kaniko', push: false) }
binding.setVariable('sh', origSh)

// Negative / security boundary tests
expectIAE { buildStep.call('other') }
expectIAE { archiveStep.call(revision: 'main', artifacts: 'dist/**') }
expectIAE { archiveStep.call(revision: sha, artifacts: ' ') }
expectIAE { archiveStep.call(revision: sha, artifacts: '**/*') }
expectIAE { archiveStep.call(revision: sha, artifacts: '.env') }
expectIAE { imageStep.call(revision: sha) }
expectIAE { gitopsStep.call(repoUrl: 'x', filePath: 'y', revision: sha, imageDigest: 'bad') }

binding.setVariable('checkout', { target -> [:] })
expectIAE { checkoutStep.call() }

files.clear()
binding.setVariable('archiveArtifacts', { Map args -> throw new IOException('未找到产物') })
try {
    archiveStep.call(revision: sha, artifacts: 'missing/**')
    assert false
} catch (IOException expected) {
    assert files.isEmpty()
}

println '共享步骤契约与生产扩展测试全部通过'
