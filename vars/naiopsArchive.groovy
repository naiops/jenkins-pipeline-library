// Keep revision.txt at the archive root for the AIOps build-revision reader.
def call(Map options) {
    String revision = options.revision
    String artifacts = options.artifacts
    if (!(revision ==~ /[0-9a-f]{40}/) || !artifacts?.trim()) {
        error '归档需要完整 Git SHA-1 和产物匹配规则'
    }
    archiveArtifacts artifacts: artifacts, fingerprint: true, allowEmptyArchive: false
    writeFile file: 'revision.txt', text: revision + '\n', encoding: 'UTF-8'
    archiveArtifacts artifacts: 'revision.txt', fingerprint: true
}
