plugins {
    id("io.micronaut.library")
}

description =
    "Operational beans every service runs: self-monitoring, readiness scope and the actuator response format."

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.get()))
    }
}

micronaut {
    version(libs.versions.micronautPlatform.get())
    processing {
        incremental(true)
        annotations("org.arguslog.*")
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    // Annotation processing is how Micronaut works, so the "no processor claimed" lint is noise.
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing", "-Werror"))
}

dependencies {
    implementation(libs.micronaut.management)
    // The health result types of management carry Jackson annotations, which javac has to resolve.
    implementation(libs.micronaut.jackson.databind)
    implementation(project(":java-sdk"))

    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(libs.assertj.core)
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}
