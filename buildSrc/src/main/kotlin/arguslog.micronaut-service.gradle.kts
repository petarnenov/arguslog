plugins {
    java
    id("io.micronaut.application")
}

val catalog = extensions.getByType<VersionCatalogsExtension>().named("libs")

fun catalogVersion(alias: String): String = catalog.findVersion(alias).get().requiredVersion

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(catalogVersion("java")))
    }
}

micronaut {
    version(catalogVersion("micronautPlatform"))
    runtime("netty")
    testRuntime("junit5")
    processing {
        incremental(true)
        annotations("org.arguslog.*")
    }
}

dependencies {
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    // Annotation processing is how Micronaut works, so the "no processor claimed" lint is noise.
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing", "-Werror"))
}

tasks.withType<Test> {
    useJUnitPlatform()
    systemProperty("file.encoding", "UTF-8")
    testLogging {
        events("passed", "skipped", "failed")
    }
}
