package io.naiops.context

import com.cloudbees.groovy.cps.NonCPS
import groovy.json.JsonOutput

/**
 * Serializable build context shared across stages and exported as build-manifest.json.
 */
class BuildContext implements Serializable {

    private static final long serialVersionUID = 1L
    static final String MANIFEST_SCHEMA_VERSION = '1.1'

    String serviceName = ''
    String gitCommit = ''
    String gitBranch = ''
    String gitUrl = ''
    String buildTool = ''
    String buildNumber = ''
    String buildUrl = ''
    String deliveryId = ''
    String releaseId = ''
    String traceId = ''
    String artifacts = ''
    String imageRef = ''
    String imageDigest = ''
    Boolean registryVerified = null
    Boolean qualityGatePassed = null
    String sbomFile = ''
    Boolean imageSigned = null
    List<Map<String, Object>> approvals = []
    List<Map<String, Object>> promotions = []
    String status = 'IN_PROGRESS'
    String failureCategory = ''
    String failureMessage = ''
    Map<String, Long> stageDurationsMs = [:]

    @NonCPS
    void recordStageDuration(String stageName, long durationMs) {
        if (stageName) {
            stageDurationsMs[stageName] = Math.max(0L, durationMs)
        }
    }

    @NonCPS
    void recordApproval(String environment, String approver, boolean autoApproved = false) {
        approvals << [
            environment : environment ?: 'default',
            approver    : approver ?: 'unknown',
            autoApproved: autoApproved
        ]
    }

    @NonCPS
    Map<String, Object> toManifestMap() {
        Map<String, Object> manifest = [:]
        manifest.schemaVersion = MANIFEST_SCHEMA_VERSION
        manifest.service = serviceName
        if (deliveryId) {
            manifest.deliveryId = deliveryId
        }
        if (releaseId || traceId) {
            Map<String, Object> tracking = [:]
            if (releaseId) {
                tracking.releaseId = releaseId
            }
            if (traceId) {
                tracking.traceId = traceId
            }
            manifest.tracking = tracking
        }
        manifest.scm = [
            revision: gitCommit,
            branch  : gitBranch,
            url     : gitUrl
        ]
        Map<String, Long> durations = [:]
        durations.putAll(stageDurationsMs)
        manifest.build = [
            tool          : buildTool,
            number        : buildNumber,
            url           : buildUrl,
            status        : status,
            stageDurations: durations
        ]
        if (artifacts) {
            manifest.artifacts = [pattern: artifacts]
        }
        if (imageRef || imageDigest) {
            manifest.image = [
                ref   : imageRef,
                digest: imageDigest
            ]
            if (registryVerified != null) {
                manifest.image.registryVerified = registryVerified
            }
        }
        if (qualityGatePassed != null) {
            manifest.qualityGate = [passed: qualityGatePassed]
        }
        if (sbomFile || imageSigned != null) {
            manifest.supplyChain = [
                sbomFile: sbomFile,
                signed  : imageSigned == true
            ]
        }
        if (!approvals.isEmpty()) {
            List<Map<String, Object>> approvalSnapshot = []
            approvalSnapshot.addAll(approvals)
            manifest.approvals = approvalSnapshot
        }
        if (!promotions.isEmpty()) {
            List<Map<String, Object>> promotionSnapshot = []
            promotionSnapshot.addAll(promotions)
            manifest.gitops = [promotions: promotionSnapshot]
        }
        if (failureCategory) {
            manifest.failure = [
                category: failureCategory,
                message : failureMessage
            ]
        }
        return manifest
    }

    @NonCPS
    String toManifestJson() {
        return JsonOutput.prettyPrint(JsonOutput.toJson(toManifestMap())) + '\n'
    }
}
