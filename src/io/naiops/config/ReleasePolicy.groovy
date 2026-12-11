package io.naiops.config

import com.cloudbees.groovy.cps.NonCPS

/** Release configuration supplied by the centrally managed Jenkins job. */
class ReleasePolicy {

    @NonCPS
    static String branchRejection(Map policy, Object branch, Object changeId, Object tagName) {
        return isTrustedBranch(policy, branch, changeId, tagName) ? '' :
            '发布策略拒绝当前构建：需受信任的源分支，且不允许变更请求或标签构建'
    }

    @NonCPS
    static boolean isTrustedBranch(Map policy, Object branch, Object changeId, Object tagName) {
        String branchName = (branch ?: '').toString().trim()
        return !changeId && !tagName && branchName && !branchName.startsWith('PR-') && !branchName.startsWith('MR-') &&
            policy?.branches instanceof List && policy.branches.contains(branchName)
    }

    @NonCPS
    static String sourceBranch(Object multibranchName, Object gitPluginBranch) {
        if (multibranchName) {
            return multibranchName.toString()
        }
        return (gitPluginBranch ?: '').toString().replaceFirst('^(refs/heads/|refs/remotes/origin/|origin/)', '')
    }

    @NonCPS
    static String imageRejection(Map policy, String repository) {
        return policy?.imageRepositories instanceof List && policy.imageRepositories.contains(repository) ? '' :
            '发布策略未授权该镜像仓库'
    }

    @NonCPS
    static Map gitOpsDecision(Map policy, Map request) {
        if (!(policy?.gitopsTargets instanceof List)) {
            return [rejection: '发布策略未配置 GitOps 目标']
        }
        Map target = policy.gitopsTargets.find { candidate ->
            candidate instanceof Map && candidate.repoUrl == request.repoUrl &&
                candidate.branch == request.branch && candidate.filePath == request.filePath &&
                candidate.imageRepository == request.imageRepository
        } as Map
        if (!target) {
            return [rejection: '发布策略未授权该 GitOps 仓库、分支、路径及镜像组合']
        }
        String rejection = imageRejection(policy, request.imageRepository as String)
        if (rejection) {
            return [rejection: rejection]
        }
        if (request.credentialsId && request.credentialsId != target.credentialsId) {
            return [rejection: 'GitOps 凭据必须由发布策略指定']
        }
        if (target.credentialsId && !(request.repoUrl ==~ /https:\/\/[^\/@?#]+\/[^?#]+/)) {
            return [rejection: '绑定 GitOps 用户名密码凭据时必须使用 HTTPS']
        }
        if ((request.dryRun != true || request.requireApproval == true) && !target.submitter?.toString()?.trim()) {
            return [rejection: 'GitOps 写入和启用审批的演练必须在发布策略中配置审批人']
        }
        return [target: target]
    }

    @NonCPS
    static Map signingDecision(Map policy, String repository, Object requestedKey) {
        String rejection = imageRejection(policy, repository)
        if (rejection) {
            return [rejection: rejection]
        }
        if (policy.signImages != true || (requestedKey && requestedKey != policy.cosignKey)) {
            return [rejection: '镜像签名及密钥引用必须由发布策略授权']
        }
        return [key: (policy.cosignKey ?: '').toString()]
    }

    @NonCPS
    static String webhookRejection(Map policy, String url, String credentialId) {
        return policy?.webhookCredentials instanceof Map && policy.webhookCredentials[url] == credentialId &&
            url.startsWith('https://') ? '' : 'Webhook Bearer 凭据必须与发布策略中的 HTTPS 目标匹配'
    }

    @NonCPS
    static String imageRepository(Object imageRef) {
        String ref = (imageRef ?: '').toString().trim()
        int tagSeparator = ref.lastIndexOf(':')
        String repository = tagSeparator > ref.lastIndexOf('/') ? ref.substring(0, tagSeparator) : ref
        return repository ==~ /[a-z0-9][a-z0-9.\-]*(?::[0-9]+)?(?:\/[a-z0-9][a-z0-9._\-]*)+/ ? repository : ''
    }
}
