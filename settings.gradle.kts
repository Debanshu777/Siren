pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
}
rootProject.name = "SirenProject"
include(":siren", ":siren-runtime-desktop", ":sample:composeApp", ":sample:androidApp", ":sample:desktopApp")
