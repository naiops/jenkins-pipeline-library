ruleset {
    ruleset('rulesets/basic.xml')
    ruleset('rulesets/imports.xml') {
        NoWildcardImports(enabled: false)
    }
    ruleset('rulesets/unused.xml')
    ruleset('rulesets/security.xml') {
        JavaIoPackageAccess(enabled: false)
    }
}
