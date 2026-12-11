package io.naiops.config

import com.cloudbees.groovy.cps.NonCPS

/** Release configuration supplied by the centrally managed Jenkins job. */
class ReleasePolicy {

    @NonCPS
    static void authorizeBranch(Map policy, Object branch, Object changeId, Object tagName) {
        if (!isTrustedBranch(policy, branch, changeId, tagName)) {
            throw new IllegalArgumentException('发布策略拒绝当前构建：需受信任的源分支，且不允许变更请求或标签构建')
        }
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
    static void authorizeImage(Map policy, String repository) {
        if (!(policy?.imageRepositories instanceof List) || !policy.imageRepositories.contains(repository)) {
            throw new IllegalArgumentException('发布策略未授权该镜像仓库')
        }
    }

    @NonCPS
    static Map authorizeGitOps(Map policy, Map request) {
        if (!(policy?.gitopsTargets instanceof List)) {
            throw new IllegalArgumentException('发布策略未配置 GitOps 目标')
        }
        Map target = policy.gitopsTargets.find { candidate ->
            candidate instanceof Map && candidate.repoUrl == request.repoUrl &&
                candidate.branch == request.branch && candidate.filePath == request.filePath &&
                candidate.imageRepository == request.imageRepository
        } as Map
        if (!target) {
            throw new IllegalArgumentException('发布策略未授权该 GitOps 仓库、分支、路径及镜像组合')
        }
        authorizeImage(policy, request.imageRepository as String)
        if (request.credentialsId && request.credentialsId != target.credentialsId) {
            throw new IllegalArgumentException('GitOps 凭据必须由发布策略指定')
        }
        if (target.credentialsId && !(request.repoUrl ==~ /https:\/\/[^\/@?#]+\/[^?#]+/)) {
            throw new IllegalArgumentException('绑定 GitOps 用户名密码凭据时必须使用 HTTPS')
        }
        if ((request.dryRun != true || request.requireApproval == true) && !target.submitter?.toString()?.trim()) {
            throw new IllegalArgumentException('GitOps 写入和启用审批的演练必须在发布策略中配置审批人')
        }
        return target
    }

    @NonCPS
    static String authorizeSigning(Map policy, String repository, Object requestedKey) {
        authorizeImage(policy, repository)
        if (policy.signImages != true || (requestedKey && requestedKey != policy.cosignKey)) {
            throw new IllegalArgumentException('镜像签名及密钥引用必须由发布策略授权')
        }
        return (policy.cosignKey ?: '').toString()
    }

    @NonCPS
    static void authorizeWebhook(Map policy, String url, String credentialId) {
        if (!(policy?.webhookCredentials instanceof Map) || policy.webhookCredentials[url] != credentialId ||
            !url.startsWith('https://')) {
            throw new IllegalArgumentException('Webhook Bearer 凭据必须与发布策略中的 HTTPS 目标匹配')
        }
    }

    @NonCPS
    static String imageRepository(Object imageRef) {
        String ref = (imageRef ?: '').toString().trim()
        int tagSeparator = ref.lastIndexOf(':')
        String repository = tagSeparator > ref.lastIndexOf('/') ? ref.substring(0, tagSeparator) : ref
        if (!(repository ==~ /[a-z0-9][a-z0-9.\-]*(?::[0-9]+)?(?:\/[a-z0-9][a-z0-9._\-]*)+/)) {
            throw new IllegalArgumentException('镜像仓库必须使用小写的 Registry 主机和仓库路径')
        }
        return repository
    }
}
