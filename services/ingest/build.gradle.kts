plugins {
    id("arguslog.micronaut-service")
}

description = "Arguslog ingest — public HTTP event endpoint, Redis Streams writer"

val libs = the<org.gradle.accessors.dm.LibrariesForLibs>()

application {
    mainClass.set("org.arguslog.ingest.IngestApplication")
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(
        listOf(
            "-Amicronaut.openapi.filename=openapi",
            "-Amicronaut.openapi.json.format=true",
            "-Amicronaut.openapi.views.spec=swagger-ui.enabled=true",
        ),
    )
}

// The platform BOM imports the Spring BOM for its Spring bridge, which this service does not use.
// Only the BOM is excluded, so a real Spring artifact would still show in the dependency report.
configurations.all {
    exclude(group = "org.springframework", module = "spring-framework-bom")
}

dependencies {
    annotationProcessor(libs.micronaut.http.validation)
    annotationProcessor(libs.micronaut.openapi.asProvider())
    compileOnly(libs.micronaut.openapi.annotations)

    implementation(libs.micronaut.jackson.databind)
    implementation(libs.micronaut.management)
    implementation(libs.micronaut.data.jdbc)
    implementation(libs.micronaut.jdbc.hikari)
    implementation(libs.micronaut.redis.lettuce)
    implementation(libs.micronaut.micrometer.core)
    implementation(libs.argon2.jvm)
    implementation(libs.bucket4j.core)
    implementation(libs.caffeine)
    implementation(project(":lib:plan-tier"))
    implementation(project(":lib:service-operations"))
    // Dogfood — reports ingest's own unhandled and logged errors back into Arguslog. No-op until
    // ARGUSLOG_DSN is configured.
    implementation(project(":java-sdk:micronaut"))
    runtimeOnly(libs.postgres.driver)
    runtimeOnly(libs.logback.classic)
    runtimeOnly(libs.snakeyaml)
    // TODO(P5): bucket4j-redis for cross-instance burst limiting; Micronaut OpenTelemetry tracing.

    testImplementation(libs.micronaut.test.junit5)
    testImplementation(libs.micronaut.http.client)
    testImplementation(libs.assertj.core)
    testImplementation(libs.testcontainers2.junit)
    testImplementation(libs.testcontainers2.postgresql)
    testImplementation(libs.flyway.core)
    testImplementation(libs.flyway.postgres)
    testImplementation(libs.wiremock.standalone)
    testImplementation(libs.mockito.junit)
    testImplementation(libs.pact.provider.junit5)
}
