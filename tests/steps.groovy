// Run the actual vars scripts with a small Jenkins step harness.
def calls = []
def files = [:]
def scmRef = new Object()
def sha = '1' * 40
def binding = new Binding([
    scm: scmRef,
    checkout: { target -> assert target.is(scmRef); [GIT_COMMIT: sha] },
    error: { String message -> throw new IllegalArgumentException(message) },
    archiveArtifacts: { Map args -> calls << args },
    writeFile: { Map args -> files[args.file] = args.text },
    withEnv: { List values, Closure body ->
        assert values == ['NAIOPS_BUILD_TOOL=npm']
        body()
    },
    libraryResource: { String path -> new File('resources', path).text },
    sh: { Map args -> assert args.script.startsWith('#!/bin/sh'); calls << args.label }
])
def shell = new GroovyShell(binding)
def checkoutStep = shell.parse(new File('vars/naiopsCheckout.groovy'))
def archiveStep = shell.parse(new File('vars/naiopsArchive.groovy'))
def buildStep = shell.parse(new File('vars/naiopsBuild.groovy'))
assert checkoutStep.call() == sha
buildStep.call('npm')
archiveStep.call(revision: sha, artifacts: 'dist/**')
assert calls == ['验证并构建 npm', [artifacts:'dist/**', fingerprint:true, allowEmptyArchive:false],
                 [artifacts:'revision.txt', fingerprint:true]]
assert files == ['revision.txt': sha + '\n']
def invalid = { Closure block ->
    try { block(); assert false: '应拒绝此输入' }
    catch (IllegalArgumentException expected) { assert expected.message }
}
invalid { buildStep.call('other') }
invalid { archiveStep.call(revision:'main', artifacts:'dist/**') }
invalid { archiveStep.call(revision:sha, artifacts:' ') }
binding.setVariable('checkout', { target -> [:] })
invalid { checkoutStep.call() }
files.clear()
binding.setVariable('archiveArtifacts', { Map args -> throw new IOException('未找到产物') })
try { archiveStep.call(revision: sha, artifacts: 'missing/**'); assert false }
catch (IOException expected) { assert files.isEmpty() }
println '共享步骤契约通过'
