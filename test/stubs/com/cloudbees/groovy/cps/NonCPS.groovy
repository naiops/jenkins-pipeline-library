package com.cloudbees.groovy.cps

import java.lang.annotation.Retention
import java.lang.annotation.RetentionPolicy

// Lightweight test-only stub for running `groovy -cp src:test/stubs tests/steps.groovy` without Jenkins runtime JARs.
@Retention(RetentionPolicy.RUNTIME)
@interface NonCPS {}
