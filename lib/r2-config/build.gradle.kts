plugins {
    `java-library`
}

description =
    "R2 / S3 connection config record — shared between api (presigns uploads) and worker (fetches sourcemaps) so the env namespace cannot drift between services."

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all", "-Werror"))
}
