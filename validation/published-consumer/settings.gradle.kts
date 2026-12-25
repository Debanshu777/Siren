import java.io.File

pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}

val repositoryPath = providers.gradleProperty("sirenRepository").orNull
val centralOnly = providers.gradleProperty("sirenCentralOnly").getOrElse("false").toBooleanStrict()
val centralRuntime = providers.gradleProperty("sirenRuntimeFromCentral").getOrElse("false").toBooleanStrict()
if (centralOnly) {
    // Includes user-home gradle.properties and ORG_GRADLE_PROJECT_sirenRepository.
    require(repositoryPath == null) { "Central-only verification forbids a sirenRepository override" }
}
require(!centralRuntime || (!centralOnly && repositoryPath != null)) {
    "Public runtime verification requires a staged SDK and no Central-only override"
}
if (centralOnly || centralRuntime) {
    require(!gradle.startParameter.isOffline && gradle.startParameter.isRefreshDependencies) {
        "Central verification requires --refresh-dependencies and online resolution"
    }
}
val sirenRepository = repositoryPath?.let { File(it).also { repository ->
    require(repository.isAbsolute && repository.isDirectory) { "sirenRepository must be an existing absolute directory" }
} }
dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository {
                if (sirenRepository != null) {
                    maven { name = "sirenStagedArtifacts"; url = uri(sirenRepository) }
                } else {
                    mavenCentral()
                }
            }
            filter {
                if (centralRuntime) {
                    // Keep both families distinct even if the local repository also contains a runtime.
                    includeModuleByRegex("io[.]github[.]debanshu777", "siren(?:-core)?(?:-android|-jvm|-iosarm64|-iossimulatorarm64)?")
                } else includeGroup("io.github.debanshu777")
            }
        }
        if (centralRuntime) exclusiveContent {
            forRepository { mavenCentral() }
            filter { includeModuleByRegex("io[.]github[.]debanshu777", "siren-runtime-.*") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "SirenPublishedConsumer"
include(":androidApp")
