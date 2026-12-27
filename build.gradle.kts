plugins {
    alias(libs.plugins.spotless) apply false
}

allprojects {
    // Stable namespace identifier, not an address. Java packages live under org.arguslog.*.
    group = "org.arguslog"
    // Default to a SNAPSHOT for local builds; CI release workflows pass -Pversion=<x.y.z>
    // which Gradle materializes as project.version BEFORE this script runs. Only override
    // when the CLI didn't supply one ("unspecified" is Gradle's sentinel).
    if (version == "unspecified") {
        version = "0.0.1-SNAPSHOT"
    }
}

subprojects {
    apply(plugin = "com.diffplug.spotless")

    extensions.configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        java {
            target("src/**/*.java")
            googleJavaFormat("1.35.0")
            removeUnusedImports()
            trimTrailingWhitespace()
            endWithNewline()
        }
        kotlinGradle {
            target("**/*.gradle.kts")
            ktlint("1.5.0")
        }
    }
}
