package io.naiops.config

import com.cloudbees.groovy.cps.NonCPS

/**
 * Loads and merges layered pipeline configuration:
 * defaults < Jenkins Folder/env fallbacks < project .naiops/pipeline.yaml < inline call params.
 */
class ConfigLoader implements Serializable {

    private static final long serialVersionUID = 1L
    static final String DEFAULT_CONFIG_RESOURCE = 'io/naiops/defaults/config.yaml'

    private final Object steps

    ConfigLoader(Object steps) {
        this.steps = steps
    }

    Map load(Map inlineOverrides = [:], String projectConfigFile = '.naiops/pipeline.yaml') {
        Map defaults = parseYaml(steps.libraryResource(DEFAULT_CONFIG_RESOURCE) as String)
        Map envFallback = buildEnvFallbacks(readEnvMap())
        Map projectCfg = [:]
        if (projectConfigFile?.trim() && steps.fileExists(projectConfigFile)) {
            String raw = steps.readFile(file: projectConfigFile, encoding: 'UTF-8') as String
            projectCfg = parseYaml(raw)
        }
        Map merged = deepMerge(defaults, envFallback)
        merged = deepMerge(merged, projectCfg)
        return deepMerge(merged, inlineOverrides ?: [:])
    }

    private Map readEnvMap() {
        try {
            def e = steps.env
            return [
                NAIOPS_REGISTRY: e?.NAIOPS_REGISTRY,
                NAIOPS_GITOPS_REPO_URL: e?.NAIOPS_GITOPS_REPO_URL,
                NAIOPS_AIOPS_WEBHOOK_URL: e?.NAIOPS_AIOPS_WEBHOOK_URL
            ]
        } catch (MissingPropertyException ignored) {
            return [:]
        }
    }

    @NonCPS
    static Map buildEnvFallbacks(Map envMap) {
        if (!envMap) {
            return [:]
        }
        Map fallbacks = [:]
        String registry = envMap.NAIOPS_REGISTRY?.toString()?.trim()
        if (registry) {
            fallbacks.image = [registry: registry]
        }
        String gitopsRepo = envMap.NAIOPS_GITOPS_REPO_URL?.toString()?.trim()
        if (gitopsRepo) {
            fallbacks.gitops = [repoUrl: gitopsRepo]
        }
        String webhookUrl = envMap.NAIOPS_AIOPS_WEBHOOK_URL?.toString()?.trim()
        if (webhookUrl) {
            fallbacks.notify = [webhookUrl: webhookUrl]
        }
        return fallbacks
    }

    private Map parseYaml(String yamlText) {
        if (!yamlText?.trim()) {
            return [:]
        }
        try {
            def parsed = steps.readYaml(text: yamlText)
            if (parsed == null) {
                return [:]
            }
            if (!(parsed instanceof Map)) {
                throw new IllegalArgumentException('配置文件顶层必须是 YAML 映射（key-value）结构')
            }
            return toSerializableMap(parsed as Map)
        } catch (MissingMethodException ignored) {
            return parseYamlText(yamlText)
        }
    }

    @NonCPS
    static Map parseYamlText(String yamlText) {
        if (!yamlText?.trim()) {
            return [:]
        }
        try {
            Class<?> slurperClass = Class.forName('groovy.yaml.YamlSlurper')
            def slurper = slurperClass.getDeclaredConstructor().newInstance()
            def parsed = slurper.parseText(yamlText)
            if (parsed == null) {
                return [:]
            }
            if (!(parsed instanceof Map)) {
                throw new IllegalArgumentException('配置文件顶层必须是 YAML 映射（key-value）结构')
            }
            return toSerializableMap(parsed as Map)
        } catch (ClassNotFoundException ignored) {
            return parseSimpleYaml(yamlText)
        }
    }

    @NonCPS
    private static Map parseSimpleYaml(String yamlText) {
        Map root = [:]
        List<Map> stack = [root]
        List<Integer> indents = [-1]

        yamlText.readLines().each { String rawLine ->
            String line = rawLine.replaceAll(/\s+#.*$/, '')
            if (!line.trim() || line.trim().startsWith('#')) {
                return
            }
            int indent = line.length() - line.replaceFirst(/^\s+/, '').length()
            String trimmed = line.trim()
            int colonIdx = trimmed.indexOf(':')
            if (colonIdx <= 0) {
                throw new IllegalArgumentException("无法解析 YAML 配置行: ${trimmed}")
            }
            String key = trimmed.substring(0, colonIdx).trim()
            String valPart = trimmed.substring(colonIdx + 1).trim()

            while (indents.size() > 1 && indent <= indents[-1]) {
                indents.remove(indents.size() - 1)
                stack.remove(stack.size() - 1)
            }
            Map current = stack[-1]
            if (!valPart) {
                Map child = [:]
                current[key] = child
                stack << child
                indents << indent
            } else {
                current[key] = parseScalar(valPart)
            }
        }
        return root
    }

    @NonCPS
    private static Object parseScalar(String raw) {
        if ((raw.startsWith("'") && raw.endsWith("'")) || (raw.startsWith('"') && raw.endsWith('"'))) {
            return raw.substring(1, raw.length() - 1)
        }
        if (raw == 'true') {
            return true
        }
        if (raw == 'false') {
            return false
        }
        if (raw == 'null' || raw == '~') {
            return null
        }
        if (raw ==~ /-?\d+/) {
            return Integer.parseInt(raw)
        }
        return raw
    }

    @NonCPS
    static Map deepMerge(Map base, Map override) {
        Map result = toSerializableMap(base ?: [:])
        if (!override) {
            return result
        }
        override.each { k, v ->
            if (v instanceof Map && result[k] instanceof Map) {
                result[k] = deepMerge(result[k] as Map, v as Map)
            } else if (v instanceof Map) {
                result[k] = toSerializableMap(v as Map)
            } else if (v instanceof List) {
                List items = []
                items.addAll(v as List)
                result[k] = items
            } else if (v != null) {
                result[k] = v
            }
        }
        return result
    }

    @NonCPS
    private static Map toSerializableMap(Map source) {
        Map copy = [:]
        source.each { k, v ->
            if (v instanceof Map) {
                copy[k] = toSerializableMap(v as Map)
            } else if (v instanceof List) {
                List items = []
                items.addAll(v as List)
                copy[k] = items
            } else {
                copy[k] = v
            }
        }
        return copy
    }
}
