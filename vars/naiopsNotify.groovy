import io.naiops.context.BuildContext
import io.naiops.config.ReleasePolicy
import io.naiops.notify.WebhookFormatter
import io.naiops.observability.Logger

// Dispatch structured build notifications to one or more webhooks (generic JSON, feishu, dingtalk, slack).
// Supports optional Bearer token auth via credentialsId and X-Naiops-Delivery idempotency header.
def call(Map options = [:]) {
    Logger log = new Logger(this, 'naiops-notify')
    boolean bestEffort = options.bestEffort != false

    String deliveryId = (options.deliveryId ?: (options.context instanceof BuildContext ? (options.context as BuildContext).deliveryId : '') ?: "${env?.JOB_NAME ?: options.service ?: 'job'}#${env?.BUILD_NUMBER ?: '0'}").toString()

    Map payload
    if (options.context instanceof BuildContext) {
        BuildContext ctx = options.context as BuildContext
        if (!ctx.deliveryId) {
            ctx.deliveryId = deliveryId
        }
        payload = ctx.toManifestMap()
    } else {
        payload = [
            schemaVersion  : BuildContext.MANIFEST_SCHEMA_VERSION,
            deliveryId     : deliveryId,
            service        : (options.service ?: env?.JOB_NAME ?: 'unknown').toString(),
            status         : (options.status ?: currentBuild?.currentResult ?: 'UNKNOWN').toString(),
            revision       : (options.revision ?: '').toString(),
            imageDigest    : (options.imageDigest ?: '').toString(),
            buildUrl       : (options.buildUrl ?: env?.BUILD_URL ?: '').toString(),
            failureCategory: (options.failureCategory ?: '').toString()
        ]
    }

    List<Map> targets = []
    if (options.targets instanceof List && !(options.targets as List).isEmpty()) {
        for (Object item : (options.targets as List)) {
            if (item instanceof Map && item.url?.toString()?.trim()) {
                targets << [
                    url          : item.url.toString().trim(),
                    format       : (item.format ?: 'generic').toString(),
                    credentialsId: item.credentialsId?.toString()?.trim() ?: ''
                ]
            }
        }
    } else if (options.webhookUrl?.toString()?.trim()) {
        targets << [
            url          : options.webhookUrl.toString().trim(),
            format       : (options.format ?: 'generic').toString(),
            credentialsId: options.credentialsId?.toString()?.trim() ?: ''
        ]
    }

    if (targets.isEmpty()) {
        log.info("未配置 webhookUrl/targets，跳过远程通知（status=${payload.status ?: payload.build?.status}）")
        return [sent: false, reason: 'no_webhook_url', results: [], payload: payload]
    }

    for (Map target : targets) {
        if (target.credentialsId) {
            Map policy = options.releasePolicy as Map
            String branch = ReleasePolicy.sourceBranch(env.BRANCH_NAME, env.GIT_BRANCH ?: options.sourceBranch)
            String rejection = ReleasePolicy.branchRejection(policy, branch, env.CHANGE_ID, env.TAG_NAME) ?:
                ReleasePolicy.webhookRejection(policy, target.url as String, target.credentialsId as String)
            if (rejection) {
                error rejection
            }
        }
    }

    List<Map> results = []
    boolean anySent = false

    for (Map target : targets) {
        String fmt
        String jsonBody
        try {
            fmt = WebhookFormatter.validateFormat(target.format)
            jsonBody = WebhookFormatter.formatJson(fmt, payload)
        } catch (IllegalArgumentException e) {
            error e.message
        }

        def sendPost = { List<String> extraEnv ->
            List<String> envVars = [
                "NAIOPS_WEBHOOK_URL=${target.url}",
                "NAIOPS_NOTIFY_PAYLOAD=${jsonBody}",
                "NAIOPS_DELIVERY_ID=${deliveryId}"
            ] + extraEnv
            withEnv(envVars) {
                sh label: "发送构建通知 (${fmt})", script: '''#!/bin/sh
set -eu
if [ -n "${NAIOPS_WEBHOOK_TOKEN:-}" ]; then
  curl -fsS --max-time 10 -X POST \
    -H 'Content-Type: application/json' \
    -H "X-Naiops-Delivery: $NAIOPS_DELIVERY_ID" \
    -H "Authorization: Bearer $NAIOPS_WEBHOOK_TOKEN" \
    --data-raw "$NAIOPS_NOTIFY_PAYLOAD" \
    "$NAIOPS_WEBHOOK_URL" >/dev/null
else
  curl -fsS --max-time 10 -X POST \
    -H 'Content-Type: application/json' \
    -H "X-Naiops-Delivery: $NAIOPS_DELIVERY_ID" \
    --data-raw "$NAIOPS_NOTIFY_PAYLOAD" \
    "$NAIOPS_WEBHOOK_URL" >/dev/null
fi
'''
            }
        }

        try {
            if (target.credentialsId) {
                withCredentials([string(credentialsId: target.credentialsId, variable: 'NAIOPS_WEBHOOK_TOKEN')]) {
                    sendPost([])
                }
            } else {
                sendPost(['NAIOPS_WEBHOOK_TOKEN='])
            }
            log.info("已发送 ${fmt} 通知至 ${Logger.redact(target.url)}")
            results << [url: Logger.redact(target.url), format: fmt, sent: true]
            anySent = true
        } catch (Throwable e) {
            if (e instanceof InterruptedException) {
                throw e
            }
            String errMsg = "发送 ${fmt} 通知失败: ${Logger.redact(e.message ?: e.class.simpleName)}"
            results << [url: Logger.redact(target.url), format: fmt, sent: false, error: errMsg]
            if (bestEffort) {
                log.warn("${errMsg}（bestEffort=true，不阻断流水线）")
            } else {
                error errMsg
            }
        }
    }

    Map response = [sent: anySent, results: results, payload: payload]
    if (!anySent && !results.isEmpty() && results[0].error) {
        response.error = results[0].error
    }
    return response
}
