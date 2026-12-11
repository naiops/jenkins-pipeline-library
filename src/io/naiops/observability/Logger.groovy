package io.naiops.observability

import com.cloudbees.groovy.cps.NonCPS

/**
 * Structured logger with built-in secret redaction.
 */
class Logger implements Serializable {

    private static final long serialVersionUID = 1L

    private final Object steps
    private final String prefix

    Logger(Object steps, String prefix = 'naiops') {
        this.steps = steps
        this.prefix = prefix
    }

    void info(String message) {
        steps.echo format('INFO', message)
    }

    void warn(String message) {
        steps.echo format('WARN', message)
    }

    void error(String message) {
        steps.echo format('ERROR', message)
    }

    @NonCPS
    String format(String level, String message) {
        return "[${prefix}][${level}] ${redact(message)}"
    }

    @NonCPS
    static String redact(String raw) {
        if (raw == null) {
            return ''
        }
        String sanitized = raw
        sanitized = sanitized.replaceAll(/(?i)(bearer\s+)[A-Za-z0-9._\-]+/, '$1***')
        sanitized = sanitized.replaceAll(/(?i)(token|password|passwd|secret|apikey|api_key)\s*([:=])\s*([^\s,'"]+)/, '$1$2***')
        sanitized = sanitized.replaceAll(/(https?:\/\/[^:\s\/]+:)([^@\s\/]+)(@)/, '$1***$3')
        return sanitized
    }
}
