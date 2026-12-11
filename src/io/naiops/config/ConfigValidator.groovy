package io.naiops.config

import com.cloudbees.groovy.cps.NonCPS

/**
 * Fail-fast validation for pipeline inputs, artifact globs, digests, and security boundaries.
 */
class ConfigValidator implements Serializable {

    private static final long serialVersionUID = 1L

    static final Set<String> SUPPORTED_BUILD_TOOLS = [
        'maven', 'gradle', 'npm', 'yarn', 'go'
    ] as Set<String>

    static final Set<String> SUPPORTED_IMAGE_BUILDERS = [
        'kaniko', 'docker', 'buildkit'
    ] as Set<String>

    static final Set<String> SUPPORTED_AGENT_MODES = [
        'label', 'kubernetes'
    ] as Set<String>

    static final Set<String> SUPPORTED_SEVERITIES = [
        'UNKNOWN', 'LOW', 'MEDIUM', 'HIGH', 'CRITICAL'
    ] as Set<String>

    @NonCPS
    static String validateSha1(Object revision, String fieldName = 'revision') {
        if (!(revision instanceof String) || !(revision ==~ /[0-9a-f]{40}/)) {
            throw new IllegalArgumentException("${fieldName} 必须为 40 位小写 Git SHA-1，当前值无效")
        }
        return revision as String
    }

    @NonCPS
    static String validateBuildTool(Object tool) {
        String value = tool?.toString()?.trim()
        if (!value || !(value in SUPPORTED_BUILD_TOOLS)) {
            throw new IllegalArgumentException(
                "构建类型必须为 ${SUPPORTED_BUILD_TOOLS.join('、')}，当前为: ${value ?: '空'}"
            )
        }
        return value
    }

    @NonCPS
    static String validateAgentMode(Object mode) {
        String value = (mode ?: 'label').toString().trim().toLowerCase()
        if (!(value in SUPPORTED_AGENT_MODES)) {
            throw new IllegalArgumentException(
                "agentMode 必须为 ${SUPPORTED_AGENT_MODES.join('、')}，当前为: ${value}"
            )
        }
        return value
    }

    @NonCPS
    static String validateArtifactPattern(Object artifacts) {
        String raw = artifacts?.toString()?.trim()
        if (!raw) {
            throw new IllegalArgumentException('产物匹配规则 artifacts 不能为空')
        }
        List<String> patterns = raw.split(',').collect { it.trim() }.findAll { it }
        if (patterns.isEmpty()) {
            throw new IllegalArgumentException('产物匹配规则 artifacts 不能为空')
        }
        for (String p : patterns) {
            if (p.startsWith('/') || p.contains('..')) {
                throw new IllegalArgumentException("产物路径不允许绝对路径或上级目录穿越: ${p}")
            }
            String lower = p.toLowerCase()
            if (lower in ['*', '**', '**/*', './**/*']) {
                throw new IllegalArgumentException("禁止归档整个工作区，请限定具体产物目录: ${p}")
            }
            for (String blocked : ['.git', '.env', '.pem', '.key', 'id_rsa']) {
                if (lower.contains(blocked)) {
                    throw new IllegalArgumentException("产物路径命中敏感文件保护规则 (${blocked}): ${p}")
                }
            }
        }
        return raw
    }

    @NonCPS
    static String validateImageDigest(Object digest) {
        String value = digest?.toString()?.trim()
        if (!isImageDigest(value)) {
            throw new IllegalArgumentException("镜像摘要必须为 sha256:<64位十六进制>，当前为: ${value ?: '空'}")
        }
        return value
    }

    @NonCPS
    static boolean isImageDigest(String value) {
        return value && value ==~ /sha256:[0-9a-f]{64}/
    }

    @NonCPS
    static String validateImageBuilder(Object builder) {
        String value = (builder ?: 'kaniko').toString().trim().toLowerCase()
        if (!(value in SUPPORTED_IMAGE_BUILDERS)) {
            throw new IllegalArgumentException(
                "镜像构建器必须为 ${SUPPORTED_IMAGE_BUILDERS.join('、')}，当前为: ${value}"
            )
        }
        return value
    }

    @NonCPS
    static String validateSeverities(Object severities) {
        String raw = (severities ?: 'HIGH,CRITICAL').toString().trim().toUpperCase()
        List<String> items = raw.split(',').collect { it.trim() }.findAll { it }
        if (items.isEmpty()) {
            throw new IllegalArgumentException('安全扫描严重级别不能为空')
        }
        for (String item : items) {
            if (!(item in SUPPORTED_SEVERITIES)) {
                throw new IllegalArgumentException("不支持的安全扫描级别: ${item}")
            }
        }
        return items.join(',')
    }

    @NonCPS
    static int validatePositiveInt(Object value, int defaultVal, int maxVal, String fieldName) {
        if (value == null) {
            return defaultVal
        }
        int parsed
        try {
            parsed = Integer.parseInt(value.toString())
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("${fieldName} 必须为正整数")
        }
        if (parsed <= 0 || parsed > maxVal) {
            throw new IllegalArgumentException("${fieldName} 必须在 1 到 ${maxVal} 之间")
        }
        return parsed
    }

    @NonCPS
    static void validatePipelineConfig(Map cfg) {
        if (cfg?.containsKey('releasePolicy')) {
            throw new IllegalArgumentException('发布策略由专用 Jenkins Job 注入，项目 YAML 禁止设置 releasePolicy')
        }
        if (!cfg) {
            throw new IllegalArgumentException('流水线配置不能为空')
        }
        if (!cfg.service?.toString()?.trim()) {
            throw new IllegalArgumentException('配置缺少 service 名称')
        }
        Map<String, List<String>> booleanFields = [
            pipeline: ['cleanWorkspace', 'disableConcurrentBuilds'],
            build: [],
            checkout: [],
            archive: ['enabled', 'manifest'],
            qualityGate: ['enabled', 'failOnViolation', 'ignoreUnfixed', 'archiveReport', 'sonarEnabled'],
            image: ['enabled', 'push'],
            supplyChain: ['enabled', 'sbomEnabled', 'archiveSbom', 'signEnabled'],
            gitops: ['enabled', 'dryRun', 'requireApproval'],
            notify: ['enabled', 'bestEffort']
        ]
        booleanFields.each { String section, List<String> fields ->
            if (cfg.containsKey(section) && !(cfg[section] instanceof Map)) {
                throw new IllegalArgumentException("配置 ${section} 必须为映射")
            }
            validateBooleanFields((cfg[section] ?: [:]) as Map, section, fields)
        }

        Map pipelineCfg = cfg.pipeline ?: [:]
        validateAgentMode(pipelineCfg.agentMode)

        Map buildCfg = cfg.build ?: [:]
        validateBuildTool(buildCfg.tool)
        validatePositiveInt(buildCfg.timeoutMinutes, 25, 180, 'build.timeoutMinutes')
        if (buildCfg.containsKey('junitReports')) {
            if (!(buildCfg.junitReports instanceof CharSequence)) {
                throw new IllegalArgumentException('配置 build.junitReports 必须为字符串')
            }
            validateArtifactPattern(buildCfg.junitReports)
        }

        Map archiveCfg = cfg.archive ?: [:]
        if (archiveCfg.enabled != false) {
            validateArtifactPattern(archiveCfg.artifacts)
        }

        Map qualityCfg = cfg.qualityGate ?: [:]
        if (qualityCfg.enabled == true && qualityCfg.severity) {
            validateSeverities(qualityCfg.severity)
        }

        Map imageCfg = cfg.image ?: [:]
        if (imageCfg.enabled == true) {
            if (!imageCfg.repository?.toString()?.trim()) {
                throw new IllegalArgumentException('启用镜像构建时必须配置 image.repository')
            }
            validateImageBuilder(imageCfg.builder)
        }

        Map gitopsCfg = cfg.gitops ?: [:]
        boolean needsPublishedImage = gitopsCfg.enabled == true || cfg.supplyChain?.enabled == true
        if (needsPublishedImage && (imageCfg.enabled != true || imageCfg.push == false)) {
            throw new IllegalArgumentException('启用 GitOps 或供应链必须开启并推送镜像（image.enabled 和 image.push）')
        }
        if (gitopsCfg.enabled == true) {
            if (!gitopsCfg.repoUrl?.toString()?.trim()) {
                throw new IllegalArgumentException('启用 GitOps 晋级时必须配置 gitops.repoUrl')
            }
            boolean hasSingleFile = gitopsCfg.filePath?.toString()?.trim() as boolean
            boolean hasEnvs = (gitopsCfg.environments instanceof List) && !(gitopsCfg.environments as List).isEmpty()
            if (!hasSingleFile && !hasEnvs) {
                throw new IllegalArgumentException('启用 GitOps 晋级时必须配置 gitops.filePath 或 gitops.environments')
            }
            if (gitopsCfg.containsKey('allowedBranches') && (!(gitopsCfg.allowedBranches instanceof List) ||
                gitopsCfg.allowedBranches.any { !(it instanceof String) || !it.trim() })) {
                throw new IllegalArgumentException('配置 gitops.allowedBranches 必须为分支名列表')
            }
            if (gitopsCfg.containsKey('environments') && !(gitopsCfg.environments instanceof List)) {
                throw new IllegalArgumentException('配置 gitops.environments 必须为列表')
            }
            if (hasEnvs) {
                gitopsCfg.environments.eachWithIndex { Object target, int index ->
                    String path = "gitops.environments[${index}]"
                    if (!(target instanceof Map) || !(target.filePath instanceof String) || !target.filePath.trim()) {
                        throw new IllegalArgumentException("配置 ${path}.filePath 必须为非空字符串")
                    }
                    validateBooleanFields(target as Map, path, ['requireApproval', 'dryRun'])
                }
            }
        }
    }

    @NonCPS
    private static void validateBooleanFields(Map values, String path, List<String> fields) {
        fields.each { String field ->
            if (values.containsKey(field) && !(values[field] instanceof Boolean)) {
                throw new IllegalArgumentException("配置 ${path}.${field} 必须为布尔值 true 或 false")
            }
        }
    }
}
