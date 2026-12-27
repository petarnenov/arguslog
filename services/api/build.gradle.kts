plugins {
    id("arguslog.micronaut-service")
}

description = "Arguslog API — REST API, Stripe webhooks, admin, Flyway owner"

val libs = the<org.gradle.accessors.dm.LibrariesForLibs>()

application {
    mainClass.set("org.arguslog.api.ApiApplication")
}

tasks.withType<JavaCompile> {
    options.compilerArgs.addAll(
        listOf(
            "-Amicronaut.openapi.filename=openapi",
            "-Amicronaut.openapi.json.format=true",
            "-Amicronaut.openapi.views.spec=swagger-ui.enabled=true",
            "-Amicronaut.openapi.security.enabled=false",
            // Nested types keep their simple name: `OrgRequest`, not `Outer_OrgRequest`.
            "-Amicronaut.openapi.schema.name.separator.empty=true",
        ),
    )
}

// The platform BOM imports the Spring BOM for its Spring bridge, which this service does not use.
// Only the BOM is excluded, so a real Spring artifact would still show in the dependency report.
configurations.all {
    exclude(group = "org.springframework", module = "spring-framework-bom")
}

// KeycloakRealmImportTest imports the realm that the Helm chart ships. Keycloak's directory import
// expects the file name <realm>-realm.json.
tasks.named<Copy>("processTestResources") {
    from("$rootDir/infra/helm/arguslog/files/realm.json") {
        rename { "arguslog-realm.json" }
    }
}

dependencies {
    annotationProcessor(libs.micronaut.http.validation)
    annotationProcessor(libs.micronaut.data.processor)
    annotationProcessor(libs.micronaut.security.processor)
    annotationProcessor(libs.micronaut.validation.processor)
    annotationProcessor(libs.micronaut.openapi.asProvider())
    compileOnly(libs.micronaut.openapi.annotations)

    implementation(libs.micronaut.jackson.databind)
    implementation(libs.micronaut.management)
    implementation(libs.micronaut.data.jdbc)
    implementation(libs.micronaut.jdbc.hikari)
    implementation(libs.micronaut.flyway)
    implementation(libs.micronaut.security.jwt)
    implementation(libs.micronaut.validation)
    implementation(libs.jakarta.validation.api)
    implementation(libs.micronaut.micrometer.core)
    implementation(libs.reactor.core)
    implementation(libs.postgres.driver)
    implementation(libs.aws.s3)
    implementation(libs.argon2.jvm)
    // Per-IP / per-JWT rate limit on the api surface (in-memory Bucket4j + Caffeine LRU
    // of buckets). bucket4j-redis is the followup for cross-instance limits.
    implementation(libs.bucket4j.core)
    implementation(libs.caffeine)
    // Shared AES-256-GCM wire format with worker — bytes-in/bytes-out, no framework leak. Stops
    // the api/worker copies from drifting on the at-rest secret format.
    implementation(project(":lib:crypto-aes-gcm"))
    implementation(project(":lib:plan-tier"))
    implementation(project(":lib:r2-config"))
    implementation(project(":lib:service-operations"))
    // Dogfood — reports the api's own unhandled and logged errors back into Arguslog. SDK
    // is no-op until ARGUSLOG_DSN is configured (always unset in tests + local dev).
    implementation(project(":java-sdk:micronaut"))
    runtimeOnly(libs.flyway.postgres)
    runtimeOnly(libs.logback.classic)
    runtimeOnly(libs.snakeyaml)
    // TODO(P4): bucket4j-redis for quotas; Micronaut OpenTelemetry tracing; Pact contracts.

    // Test sources read controllers whose class files carry these annotations.
    testCompileOnly(libs.micronaut.openapi.annotations)
    testImplementation(libs.micronaut.test.junit5)
    testImplementation(libs.micronaut.http.client)
    testImplementation(libs.assertj.core)
    testImplementation(libs.logback.classic)
    testImplementation(libs.testcontainers2.junit)
    testImplementation(libs.testcontainers2.postgresql)
    testImplementation(libs.testcontainers.keycloak)
    testImplementation(libs.wiremock.standalone)
    testImplementation(libs.mockito.junit)
}
