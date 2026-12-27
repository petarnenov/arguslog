rootProject.name = "buildSrc"

// The build's own catalog, so that plugin versions are declared once for buildSrc and the services.
dependencyResolutionManagement {
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}
