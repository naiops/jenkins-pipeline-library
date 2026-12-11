import io.naiops.config.ConfigLoader
import io.naiops.config.ConfigValidator
import io.naiops.config.ReleasePolicy
import io.naiops.context.BuildContext
import io.naiops.observability.ErrorClassifier
import io.naiops.observability.Logger

// Opinionated production CI/CD pipeline driven by .naiops/pipeline.yaml + inline overrides.
// Supports both label-based agents (default) and Kubernetes Pod Templates (agentMode: 'kubernetes').
def call(Map inlineConfig = [:]) {
    String configFile = (inlineConfig.configFile ?: '.naiops/pipeline.yaml').toString()
    Map overrides = [:]
    overrides.putAll(inlineConfig ?: [:])
    overrides.remove('configFile')
    Map releasePolicy = (overrides.remove('releasePolicy') ?: [:]) as Map

    String agentMode
    try {
        agentMode = ConfigValidator.validateAgentMode(inlineConfig.agentMode)
    } catch (IllegalArgumentException e) {
        error e.message
    }
    boolean isK8s = (agentMode == 'kubernetes')
    int pipelineTimeout = ConfigValidator.validatePositiveInt(inlineConfig.timeoutMinutes, 45, 240, 'timeoutMinutes')
    String agentLabel = (inlineConfig.agentLabel ?: '').toString()

    BuildContext ctx = new BuildContext()
    Map cfg = [:]
    boolean configReady = false
    List<Map> gitOpsRequests = []
    String currentStage = 'Init'
    Logger log = new Logger(this, 'naiops-pipeline')

    def runInContainer = { String containerName, Closure body ->
        if (isK8s && containerName) {
            container(containerName) {
                body()
            }
        } else {
            body()
        }
    }

    def resolveBuildContainer = { String tool ->
        if (tool in ['maven', 'gradle']) {
            return 'maven'
        }
        if (tool in ['npm', 'yarn']) {
            return 'node'
        }
        return ''
    }

    def isBranchAllowed = { String branch, Object allowed ->
        if (!(allowed instanceof List) || (allowed as List).isEmpty()) {
            return true
        }
        String normalized = (branch ?: '').replaceFirst('^origin/', '').trim()
        return (allowed as List).any { it?.toString()?.trim() == normalized || it?.toString()?.trim() == branch }
    }

    def executePipelineBody = {
        try {
            timeout(time: pipelineTimeout, unit: 'MINUTES') {
                stage('检出与配置校验') {
                    currentStage = '检出与配置校验'
                    long startMs = System.currentTimeMillis()
                    if (inlineConfig.cleanWorkspace != false) {
                        deleteDir()
                    }
                    def scmMeta = naiopsCheckout(returnMetadata: true, retryCount: 2, timeoutMinutes: 10)
                    cfg = new ConfigLoader(this).load(overrides, configFile)
                    ConfigValidator.validatePipelineConfig(cfg)

                    ctx.serviceName = cfg.service.toString()
                    ctx.gitCommit = scmMeta.revision
                    ctx.gitBranch = scmMeta.branch
                    ctx.gitUrl = scmMeta.url
                    ctx.buildTool = cfg.build.tool.toString()
                    ctx.buildNumber = (env?.BUILD_NUMBER ?: '').toString()
                    ctx.buildUrl = (env?.BUILD_URL ?: '').toString()
                    ctx.deliveryId = "${env?.JOB_NAME ?: ctx.serviceName}#${ctx.buildNumber ?: '0'}"
                    ctx.releaseId = (env?.AIOPS_RELEASE_ID ?: '').toString().trim()
                    ctx.traceId = (env?.AIOPS_TRACE_ID ?: '').toString().trim()
                    if (env != null) {
                        env.SOURCE_REVISION = ctx.gitCommit
                    }
                    String sourceBranch = ReleasePolicy.sourceBranch(env.BRANCH_NAME, env.GIT_BRANCH ?: ctx.gitBranch)
                    boolean trustedRelease = ReleasePolicy.isTrustedBranch(releasePolicy, sourceBranch, env.CHANGE_ID, env.TAG_NAME)
                    if (!trustedRelease) {
                        if (cfg.image?.enabled == true && cfg.image.push != false) {
                            cfg.image.enabled = false
                        }
                        cfg.supplyChain.enabled = false
                        cfg.gitops.enabled = false
                        if (cfg.notify.credentialsId || (cfg.notify.targets instanceof List &&
                            cfg.notify.targets.any { it instanceof Map && it.credentialsId })) {
                            cfg.notify.enabled = false
                        }
                        log.info('本次构建未获发布策略授权，仅运行 CI 和已配置的非发布步骤')
                    }
                    if (cfg.image?.enabled == true && cfg.image.push != false) {
                        String rejection = ReleasePolicy.imageRejection(releasePolicy, cfg.image.repository.toString())
                        if (rejection) {
                            error rejection
                        }
                    }
                    if (cfg.supplyChain?.enabled == true && cfg.supplyChain.signEnabled == true) {
                        Map decision = ReleasePolicy.signingDecision(releasePolicy, cfg.image.repository.toString(), cfg.supplyChain.cosignKey)
                        if (decision.rejection) {
                            error decision.rejection
                        }
                    }
                    if (cfg.gitops?.enabled == true && isBranchAllowed(ctx.gitBranch, cfg.gitops.allowedBranches)) {
                        Map gitops = cfg.gitops as Map
                        List<Map> targets = gitops.environments ?: [[name: 'default', filePath: gitops.filePath, requireApproval: gitops.requireApproval]]
                        for (Map target : targets) {
                            Map request = [
                                repoUrl: target.repoUrl ?: gitops.repoUrl,
                                branch: target.branch ?: gitops.branch,
                                filePath: target.filePath,
                                imageRepository: cfg.image.repository,
                                credentialsId: target.credentialsId ?: gitops.credentialsId,
                                dryRun: (target.containsKey('dryRun') ? target.dryRun : gitops.dryRun) == true,
                                requireApproval: target.requireApproval,
                                approvalTimeoutMinutes: target.approvalTimeoutMinutes,
                                retryCount: gitops.retryCount,
                                environment: target.name ?: 'default'
                            ]
                            Map decision = ReleasePolicy.gitOpsDecision(releasePolicy, request)
                            if (decision.rejection) {
                                error decision.rejection
                            }
                            gitOpsRequests << request
                        }
                    }
                    configReady = true
                    ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                    log.info("服务=${ctx.serviceName}，版本=${ctx.gitCommit}，工具=${ctx.buildTool}，模式=${agentMode}")
                }

                stage('测试与构建') {
                    currentStage = '测试与构建'
                    long startMs = System.currentTimeMillis()
                    try {
                        runInContainer(resolveBuildContainer(ctx.buildTool)) {
                            naiopsBuild(
                                tool: cfg.build.tool,
                                dir: cfg.build.dir ?: '.',
                                timeoutMinutes: cfg.build.timeoutMinutes ?: 25,
                                junitReports: cfg.build.junitReports
                            )
                        }
                    } finally {
                        ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                    }
                }
                if (currentBuild.currentResult == 'UNSTABLE') {
                    log.warn('测试结果为 UNSTABLE，跳过后续交付阶段')
                    return
                }

                if (cfg.qualityGate?.enabled == true) {
                    stage('安全与质量门禁') {
                        currentStage = '安全与质量门禁'
                        long startMs = System.currentTimeMillis()
                        runInContainer('trivy') {
                            def res = naiopsQualityGate(cfg.qualityGate as Map)
                            ctx.qualityGatePassed = res.passed == true
                        }
                        ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                    }
                }

                if (cfg.image?.enabled == true) {
                    stage('容器镜像构建') {
                        currentStage = '容器镜像构建'
                        long startMs = System.currentTimeMillis()
                        String imgContainer = (cfg.image.builder ?: 'kaniko') == 'kaniko' ? 'kaniko' : ''
                        runInContainer(imgContainer) {
                            Map imgOpts = [:]
                            imgOpts.putAll(cfg.image as Map)
                            imgOpts.revision = ctx.gitCommit
                            imgOpts.sourceBranch = ctx.gitBranch
                            imgOpts.releasePolicy = releasePolicy
                            def img = naiopsImageBuild(imgOpts)
                            ctx.imageRef = img.imageRef
                            ctx.imageDigest = img.imageDigest
                            ctx.registryVerified = img.registryVerified == true
                        }
                        ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                    }
                }

                if (cfg.supplyChain?.enabled == true && ctx.imageDigest) {
                    stage('供应链加固') {
                        currentStage = '供应链加固'
                        long startMs = System.currentTimeMillis()
                        Map scOpts = [:]
                        scOpts.putAll(cfg.supplyChain as Map)
                        scOpts.imageRef = ctx.imageRef
                        scOpts.imageDigest = ctx.imageDigest
                        scOpts.sourceBranch = ctx.gitBranch
                        scOpts.releasePolicy = releasePolicy
                        def sc = naiopsSupplyChain(scOpts)
                        ctx.sbomFile = sc.sbomFile
                        ctx.imageSigned = sc.signed == true
                        ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                    }
                }

                if (cfg.archive?.enabled != false) {
                    stage('产物归档') {
                        currentStage = '产物归档'
                        long startMs = System.currentTimeMillis()
                        naiopsArchive(
                            revision: ctx.gitCommit,
                            artifacts: cfg.archive.artifacts
                        )
                        ctx.artifacts = cfg.archive.artifacts.toString()
                        ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                    }
                }

                if (gitOpsRequests) {
                    stage('GitOps 晋级') {
                        currentStage = 'GitOps 晋级'
                        long startMs = System.currentTimeMillis()
                        try {
                            for (Map request : gitOpsRequests) {
                                def promotion = naiopsGitOpsPromote(request + [
                                    service: ctx.serviceName, revision: ctx.gitCommit, imageDigest: ctx.imageDigest,
                                    sourceBranch: ctx.gitBranch, releasePolicy: releasePolicy, context: ctx
                                ])
                                ctx.promotions << [
                                    environment: request.environment,
                                    branch: promotion.branch,
                                    filePath: promotion.filePath,
                                    imageDigest: promotion.imageDigest,
                                    dryRun: promotion.dryRun == true
                                ]
                            }
                        } finally {
                            ctx.recordStageDuration(currentStage, System.currentTimeMillis() - startMs)
                        }
                    }
                }
            }
            ctx.status = currentBuild.currentResult
        } catch (Throwable err) {
            recordFailure(ctx, err, currentStage)
            throw err
        } finally {
            try {
                if (configReady && cfg.notify?.enabled == true) {
                    naiopsNotify(
                        webhookUrl: cfg.notify.webhookUrl,
                        format: cfg.notify.format ?: 'generic',
                        credentialsId: cfg.notify.credentialsId,
                        targets: cfg.notify.targets,
                        bestEffort: cfg.notify.bestEffort != false,
                        context: ctx,
                        sourceBranch: ctx.gitBranch,
                        releasePolicy: releasePolicy
                    )
                }
            } catch (Exception notifyFailure) {
                if (!(ctx.status in ['FAILURE', 'ABORTED']) || notifyFailure instanceof InterruptedException) {
                    recordFailure(ctx, notifyFailure, '通知')
                    throw notifyFailure
                }
                log.warn("最终通知失败：${notifyFailure.message}")
            } finally {
                if (configReady && cfg.archive?.enabled != false && cfg.archive?.manifest != false) {
                    try {
                        writeFile file: 'build-manifest.json', text: ctx.toManifestJson(), encoding: 'UTF-8'
                        archiveArtifacts artifacts: 'build-manifest.json', fingerprint: true
                    } catch (Exception manifestFailure) {
                        if (!(ctx.status in ['FAILURE', 'ABORTED']) || manifestFailure instanceof InterruptedException) {
                            throw manifestFailure
                        }
                        log.warn("最终构建清单归档失败：${manifestFailure.message}")
                    }
                }
            }
        }
    }

    if (isK8s) {
        String podYaml = libraryResource((inlineConfig.podTemplateResource ?: 'io/naiops/pod-templates/ci-agent.yaml').toString())
        podTemplate(yaml: podYaml) {
            node(POD_LABEL) {
                executePipelineBody()
            }
        }
    } else {
        node(agentLabel) {
            executePipelineBody()
        }
    }

    return ctx
}

private void recordFailure(BuildContext ctx, Throwable failure, String stageName) {
    ctx.status = failure instanceof InterruptedException ? 'ABORTED' : 'FAILURE'
    ctx.failureCategory = ErrorClassifier.classify(failure, stageName)
    ctx.failureMessage = Logger.redact(failure.message ?: failure.class.simpleName)
}
