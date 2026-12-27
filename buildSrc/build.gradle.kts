plugins {
    `kotlin-dsl`
}

repositories {
    gradlePluginPortal()
    mavenCentral()
}

dependencies {
    implementation("io.micronaut.gradle:micronaut-gradle-plugin:${libs.versions.micronautGradlePlugin.get()}")
    // The Micronaut plugin brings spotless-lib 2.x into the buildSrc class loader, where it shadows
    // the one of the spotless plugin of the root build. Both halves of that library must then sit
    // in the same loader, at the version the plugin is built with.
    implementation("com.diffplug.spotless:spotless-lib:${libs.versions.spotlessLib.get()}")
    implementation("com.diffplug.spotless:spotless-lib-extra:${libs.versions.spotlessLib.get()}")
}
