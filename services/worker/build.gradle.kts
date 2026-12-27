plugins {
    id("arguslog.micronaut-service")
}

description = "Arguslog worker — consumes Redis Streams, scrubs/fingerprints/persists, dispatches alerts"

val libs = the<org.gradle.accessors.dm.LibrariesForLibs>()

application {
    mainClass.set("org.arguslog.worker.WorkerApplication")
}

// The platform BOM imports the Spring BOM for its Spring bridge, which this service does not use.
// Only the BOM is excluded, so a real Spring artifact would still show in the dependency report.
configurations.all {
    exclude(group = "org.springframework", module = "spring-framework-bom")
}

dependencies {
    annotationProcessor(libs.micronaut.http.validation)

    implementation(libs.micronaut.jackson.databind)
    implementation(libs.micronaut.management)
    implementation(libs.micronaut.data.jdbc)
    implementation(libs.micronaut.jdbc.hikari)
    implementation(libs.micronaut.redis.lettuce)
    implementation(libs.micronaut.micrometer.core)
    implementation(libs.aws.s3)
    implementation(libs.caffeine)
    // Shared AES-256-GCM wire format with api — bytes-in/bytes-out, no framework leak. Stops
    // the api/worker copies from drifting on the at-rest secret format.
    implementation(project(":lib:crypto-aes-gcm"))
    implementation(project(":lib:plan-tier"))
    implementation(project(":lib:r2-config"))
    implementation(project(":lib:service-operations"))
    // Dogfood — reports the worker's own unhandled and logged errors back into Arguslog. No-op
    // until ARGUSLOG_DSN is configured.
    implementation(project(":java-sdk:micronaut"))
    runtimeOnly(libs.postgres.driver)
    runtimeOnly(libs.logback.classic)
    runtimeOnly(libs.snakeyaml)
    // TODO(P3): telegram-bot, resend-java, Micronaut OpenTelemetry tracing.

    testImplementation(libs.micronaut.test.junit5)
    testImplementation(libs.micronaut.http.client)
    testImplementation(libs.assertj.core)
    testImplementation(libs.testcontainers2.junit)
    testImplementation(libs.testcontainers2.postgresql)
    testImplementation(libs.testcontainers2.localstack)
    testImplementation(libs.testcontainers.redis)
    testImplementation(libs.flyway.core)
    testImplementation(libs.flyway.postgres)
    testImplementation(libs.wiremock.standalone)
    testImplementation(libs.mockito.junit)
    testImplementation(libs.awaitility)
    // ingest classes for the in-process end-to-end test (P1 milestone #4).
    // Test-scoped so the production worker JAR doesn't pull in ingest.
    testImplementation(project(":services:ingest"))
}
