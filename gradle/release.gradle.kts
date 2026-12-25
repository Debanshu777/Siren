import java.io.File

val selectedComponent = SirenComponent.fromId(providers.gradleProperty("sirenReleaseComponent").orElse("sdk").get())
require(selectedComponent != SirenComponent.MOBILE) { "Mobile publishing is unavailable in this checkout" }
val runtimePin = providers.gradleProperty("sirenRuntimeVersion")

// Check the resolved graph, including task exclusions, before the publishing plugin can register
// either local repository for upload. Ordinary staging and the separate model plugin are unaffected.
gradle.taskGraph.whenReady {
    SirenReleaseChecks.requireCompleteCentralPublication(allTasks.filter { it.enabled }.mapTo(mutableSetOf()) { it.path }, selectedComponent)
}

tasks.register<ValidateSirenRelease>("validateSirenRelease") {
    group = "publishing"
    description = "Validate main-only stable version, unpublished coordinate/tag and curated release notes"
    propertiesFile.set(layout.projectDirectory.file("gradle.properties"))
    component.set(selectedComponent)
    runtimeVersion.set(runtimePin)
    publicationVersion.set(providers.gradleProperty(selectedComponent.versionKey))
    changelogFile.set(layout.projectDirectory.file(if (selectedComponent == SirenComponent.SDK) "CHANGELOG.md" else "docs/runtime-changelog.md"))
    confirmVersion.set(providers.gradleProperty("confirmVersion").orElse(providers.environmentVariable("CONFIRM_VERSION")).orElse(""))
    branchRef.set(providers.environmentVariable("GITHUB_REF").orElse(providers.gradleProperty("releaseRef")).orElse(""))
    repository.set(providers.environmentVariable("GITHUB_REPOSITORY").orElse("Debanshu777/Siren"))
    expectedCommit.set(providers.environmentVariable("GITHUB_SHA").orElse(""))
    githubToken.set(providers.environmentVariable("GH_TOKEN").orElse(providers.environmentVariable("GITHUB_TOKEN")).orElse(""))
    githubOutputPath.set(providers.environmentVariable("GITHUB_OUTPUT").orElse(""))
    notesFile.set(layout.buildDirectory.file("reports/release/siren-release-notes.md"))
    metadataFile.set(layout.buildDirectory.file("reports/release/version.json"))
}

// Each release has a disjoint inventory. SDK staging can also build the runtime for local consumers,
// but only the selected publications are budgeted, signed for deployment and uploaded to Central.
fun stagingCheck(part: SirenComponent): String = when (part) {
    SirenComponent.SDK -> "verifySirenStagedPublication"
    SirenComponent.MOBILE -> "verifyMobileRuntimeStaging"
    SirenComponent.DESKTOP -> "verifyDesktopRuntimeStaging"
}
fun deliveryCheck(part: SirenComponent): String = when (part) {
    SirenComponent.SDK -> "verifySirenCentralPublication"
    SirenComponent.MOBILE -> "verifyMobileRuntimeDelivery"
    SirenComponent.DESKTOP -> "verifyDesktopRuntimeDelivery"
}

for (part in listOf(SirenComponent.SDK, SirenComponent.DESKTOP)) {
    val prefix = if (part == SirenComponent.SDK) "" else "${part.id}-"
    tasks.register<VerifySirenStagedPublication>(stagingCheck(part)) {
        group = "verification"
        description = "Check the inventory and monthly publishing budget for ${part.title}"
        val modules = if (part == SirenComponent.SDK) listOf("siren") else part.projects
        dependsOn(modules.map { ":${it}:publishAllPublicationsToStagingRepository" })
        stagingRepository.set(layout.buildDirectory.dir("staging-repository"))
        component.set(part)
        runtimeVersion.set(runtimePin)
        releaseVersion.set(providers.gradleProperty(part.versionKey))
        requireSignatures.set(providers.gradleProperty("sirenSigningPreflight").map { it.toBooleanStrict() }.orElse(false))
        priorBytes.set(providers.gradleProperty("sirenMonthlyBytesUsed").map { it.toLong() }.orElse(0L))
        reportFile.set(layout.buildDirectory.file("reports/release/${prefix}staged-delivery.json"))
    }
    tasks.register<VerifySirenCentralPublication>(deliveryCheck(part)) {
        group = "publishing"
        description = "Verify public delivery of the signed ${part.title} publication"
        component.set(part)
        releaseVersion.set(providers.gradleProperty(part.versionKey))
        attempts.set(90)
        pauseSeconds.set(20)
        reportFile.set(layout.buildDirectory.file("reports/release/${prefix}central-delivery.json"))
    }
}
tasks.register("verifySelectedSirenStaging") { dependsOn(stagingCheck(selectedComponent)) }
tasks.register("verifySelectedSirenDelivery") { dependsOn(deliveryCheck(selectedComponent)) }

tasks.register<ValidatePublishedSirenConsumer>("validateCentralSirenConsumer") {
    group = "verification"
    description = "Verify an independent relocated consumer using only publicly delivered Maven Central coordinates"
    dependsOn("prepareSpeechModels", "verifySirenCentralPublication")
    fixtureDirectory.set(layout.projectDirectory.dir("validation/published-consumer"))
    modelDirectory.set(layout.projectDirectory.dir("models"))
    releaseVersion.set(providers.gradleProperty("sirenVersion"))
    appleTargets.set(System.getProperty("os.name").contains("Mac", ignoreCase = true))
    useStagingRepository.set(false)
    val temporary = providers.environmentVariable("RUNNER_TEMP").orElse(System.getProperty("java.io.tmpdir"))
    val run = providers.environmentVariable("GITHUB_RUN_ID").orElse(rootDir.absolutePath.hashCode().toUInt().toString())
    val attempt = providers.environmentVariable("GITHUB_RUN_ATTEMPT").orElse("local")
    workspaceDirectory.set(layout.dir(temporary.zip(run.zip(attempt) { id, count -> "siren-central-consumer-$id-$count" }) { parent, name -> File(parent, name) }))
    reportFile.set(layout.buildDirectory.file("reports/validation/central-consumer.json"))
}

tasks.register<ValidatePublishedSirenConsumer>("validatePublishedSirenConsumer") {
    group = "verification"
    description = "Stage all supported publications and verify an independent relocated Maven consumer"
    val apple = System.getProperty("os.name").contains("Mac", ignoreCase = true)
    dependsOn("prepareSpeechModels")
    if (apple) dependsOn(":siren:publishAllPublicationsToStagingRepository")
    else dependsOn(":siren:publishKotlinMultiplatformPublicationToStagingRepository",
        ":siren:publishJvmPublicationToStagingRepository", ":siren:publishAndroidPublicationToStagingRepository")
    fixtureDirectory.set(layout.projectDirectory.dir("validation/published-consumer"))
    stagingRepository.set(layout.buildDirectory.dir("staging-repository"))
    modelDirectory.set(layout.projectDirectory.dir("models"))
    releaseVersion.set(providers.gradleProperty("sirenVersion"))
    appleTargets.set(apple)
    val temporary = providers.environmentVariable("RUNNER_TEMP").orElse(System.getProperty("java.io.tmpdir"))
    val run = providers.environmentVariable("GITHUB_RUN_ID").orElse(rootDir.absolutePath.hashCode().toUInt().toString())
    val attempt = providers.environmentVariable("GITHUB_RUN_ATTEMPT").orElse("local")
    workspaceDirectory.set(layout.dir(temporary.zip(run.zip(attempt) { id, count -> "siren-consumer-$id-$count" }) { parent, name -> File(parent, name) }))
    reportFile.set(layout.buildDirectory.file("reports/validation/published-consumer.json"))
}
