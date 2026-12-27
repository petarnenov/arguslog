import com.vanniktech.maven.publish.JavaLibrary
import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.SonatypeHost

plugins {
    `java-library`
    alias(libs.plugins.mavenPublish)
}

// Released together with java-sdk, always at the same version.
version = project(":java-sdk").version

base {
    archivesName.set("java-sdk-micronaut")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(libs.versions.java.get()))
    }
}

dependencies {
    implementation(platform("io.micronaut.platform:micronaut-platform:${libs.versions.micronautPlatform.get()}"))
    api(project(":java-sdk"))
    implementation("io.micronaut:micronaut-context")
    implementation("io.micronaut:micronaut-http")
    implementation("org.slf4j:slf4j-api")

    // Optional: each hook is installed only when the application brings the library.
    compileOnly("io.micronaut:micronaut-http-server")
    compileOnly(libs.logback.classic)

    // Tests declare controllers and beans; the published code has none.
    testAnnotationProcessor(platform("io.micronaut.platform:micronaut-platform:${libs.versions.micronautPlatform.get()}"))
    testAnnotationProcessor("io.micronaut:micronaut-inject-java")

    testImplementation("io.micronaut:micronaut-http-server-netty")
    testImplementation("io.micronaut:micronaut-jackson-databind")
    testImplementation("io.micronaut:micronaut-http-client")
    testImplementation("io.micronaut:micronaut-websocket")
    testImplementation(libs.logback.classic)
    testImplementation(libs.reactor.core)
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation(libs.assertj.core)
    testRuntimeOnly("io.micronaut.reactor:micronaut-reactor")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-parameters", "-Xlint:all,-processing", "-Werror"))
}

tasks.withType<Test> {
    useJUnitPlatform()
}

mavenPublishing {
    publishToMavenCentral(SonatypeHost.CENTRAL_PORTAL, automaticRelease = true)
    configure(JavaLibrary(javadocJar = JavadocJar.Javadoc(), sourcesJar = true))
    coordinates("org.arguslog", "java-sdk-micronaut", project.version.toString())
    signAllPublications()

    pom {
        name.set("Arguslog Micronaut SDK")
        description.set(
            "Reports unhandled errors of Micronaut applications to Arguslog (https://github.com/petarnenov/arguslog). " +
                "Configured with arguslog.* properties.",
        )
        url.set("https://github.com/petarnenov/arguslog/tree/main/java-sdk")
        inceptionYear.set("2026")
        licenses {
            license {
                name.set("Apache-2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("arguslog")
                name.set("Arguslog team")
                url.set("https://github.com/petarnenov/arguslog")
            }
        }
        scm {
            url.set("https://github.com/petarnenov/arguslog")
            connection.set("scm:git:git://github.com/petarnenov/arguslog.git")
            developerConnection.set("scm:git:ssh://git@github.com/petarnenov/arguslog.git")
        }
    }
}
