pluginManagement { repositories { gradlePluginPortal(); mavenCentral() } }
rootProject.name = "SirenDesktopRuntimeConsumer"
val local = providers.gradleProperty("runtimeRepository").orNull
val central = providers.gradleProperty("centralOnly").orElse("false").get().toBooleanStrict()
require(central == (local == null)) { "Supply a staging repository or select Central exclusively" }
if (central) require(!gradle.startParameter.isOffline && gradle.startParameter.isRefreshDependencies) {
    "Public verification requires an online refresh"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        if (local != null) {
            require(file(local).isDirectory && java.io.File(local).isAbsolute)
            exclusiveContent {
                forRepository { maven { url = uri(local) } }
                filter { includeGroup("io.github.debanshu777") }
            }
        }
        mavenCentral()
    }
}
