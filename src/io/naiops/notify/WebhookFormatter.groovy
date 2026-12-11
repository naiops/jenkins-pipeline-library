package io.naiops.notify

import com.cloudbees.groovy.cps.NonCPS
import groovy.json.JsonOutput

/**
 * Formats build notification payloads for generic JSON webhooks (AIOps/custom)
 * as well as common ChatOps channels (feishu, dingtalk, slack).
 */
class WebhookFormatter implements Serializable {

    private static final long serialVersionUID = 1L

    static final Set<String> SUPPORTED_FORMATS = [
        'generic', 'feishu', 'dingtalk', 'slack'
    ] as Set<String>

    @NonCPS
    static String validateFormat(Object format) {
        String value = (format ?: 'generic').toString().trim().toLowerCase()
        if (!(value in SUPPORTED_FORMATS)) {
            throw new IllegalArgumentException(
                "不支持的通知格式: ${value}（支持 ${SUPPORTED_FORMATS.join('、')}）"
            )
        }
        return value
    }

    @NonCPS
    static String formatJson(String format, Map payload) {
        String resolved = validateFormat(format)
        if (resolved == 'generic') {
            return JsonOutput.toJson(payload ?: [:])
        }

        String service = (payload?.service ?: 'unknown').toString()
        String status = (payload?.build?.status ?: payload?.status ?: 'UNKNOWN').toString()
        String revision = (payload?.scm?.revision ?: payload?.revision ?: '').toString()
        String shortRev = revision.length() >= 8 ? revision.substring(0, 8) : revision
        String digest = (payload?.image?.digest ?: payload?.imageDigest ?: '').toString()
        String buildUrl = (payload?.build?.url ?: payload?.buildUrl ?: '').toString()
        String failCat = (payload?.failure?.category ?: payload?.failureCategory ?: '').toString()

        String title = "[${status}] ${service}${shortRev ? ' @ ' + shortRev : ''}"
        List<String> lines = [
            "服务: ${service}",
            "状态: ${status}"
        ]
        if (shortRev) {
            lines << "版本: ${shortRev}"
        }
        if (digest) {
            lines << "镜像摘要: ${digest}"
        }
        if (failCat) {
            lines << "故障分类: ${failCat}"
        }
        if (buildUrl) {
            lines << "构建链接: ${buildUrl}"
        }
        String summaryText = lines.join('\n')

        if (resolved == 'feishu') {
            return JsonOutput.toJson([
                msg_type: 'text',
                content : [text: "${title}\n${summaryText}"]
            ])
        }
        if (resolved == 'dingtalk') {
            String mdBody = lines.collect { "- ${it}" }.join('\n')
            return JsonOutput.toJson([
                msgtype : 'markdown',
                markdown: [
                    title: title,
                    text : "### ${title}\n${mdBody}"
                ]
            ])
        }
        // slack
        return JsonOutput.toJson([
            text: "*${title}*\n${summaryText}"
        ])
    }
}
