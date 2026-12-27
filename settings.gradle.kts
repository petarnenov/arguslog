@file:Suppress("UnstableApiUsage")

pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

rootProject.name = "arguslog"

include(
    ":services:ingest",
    ":services:worker",
    ":services:api",
    ":java-sdk",
    ":java-sdk:micronaut",
    ":lib:crypto-aes-gcm",
    ":lib:plan-tier",
    ":lib:r2-config",
    ":lib:service-operations",
)
