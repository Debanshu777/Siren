import java.io.IOException
import java.io.File
import java.nio.file.Files
import kotlin.test.*

class SirenReleaseChecksTest {
    @Test fun centralDeploymentRequiresBothRegisteredSdkFamiliesAndAllTenPublications() {
        val publications = setOf("Android", "Jvm", "KotlinMultiplatform", "IosSimulatorArm64", "IosArm64")
        val complete = setOf("siren", "siren-core").flatMap { name ->
            listOf(":$name:prepareMavenCentralPublishing") +
                publications.map { ":$name:publish${it}PublicationToMavenCentralRepository" }
        }.toSet()
        assertEquals(12, complete.size)
        SirenReleaseChecks.requireCompleteCentralPublication(complete)
        for (omitted in complete) {
            val failure = assertFailsWith<IllegalStateException> {
                SirenReleaseChecks.requireCompleteCentralPublication(complete - omitted)
            }
            assertTrue(omitted in failure.message.orEmpty())
        }
        for (name in listOf("siren", "siren-core")) {
            val oneFamily = complete.filter { it.startsWith(":$name:") }.toSet()
            assertFailsWith<IllegalStateException> { SirenReleaseChecks.requireCompleteCentralPublication(oneFamily) }
            for (task in listOf("publishToMavenCentral", "publishAndReleaseToMavenCentral",
                "publishAllPublicationsToMavenCentralRepository", "publishJvmPublicationToMavenCentralRepository",
                "enableAutomaticMavenCentralPublishing", "prepareMavenCentralPublishing")) {
                assertFailsWith<IllegalStateException> {
                    SirenReleaseChecks.requireCompleteCentralPublication(setOf(":$name:$task"))
                }
            }
        }
        SirenReleaseChecks.requireCompleteCentralPublication(setOf(
            ":siren-core:publishAllPublicationsToStagingRepository", ":siren:signJvmPublication",
            ":siren:publishJvmPublicationToMavenLocal", ":verifySirenCentralPublication",
            ":models:publishAndReleaseToMavenCentral", ":siren:dropMavenCentralDeployment",
        ))
    }

    @Test fun runtimeReleasesAreSeparateFromEachOtherAndTheSdk() {
        val full = SirenComponent.entries.associateWith { component ->
            component.projects.flatMap { project ->
                listOf(":${project}:prepareMavenCentralPublishing") +
                    component.targets.map { ":${project}:publish${it}PublicationToMavenCentralRepository" }
            }.toSet()
        }
        val runtime = "0.1.0"
        for (part in listOf(SirenComponent.MOBILE, SirenComponent.DESKTOP)) {
            val graph = full.getValue(part)
            SirenReleaseChecks.requireCompleteCentralPublication(graph, part)
            assertFailsWith<IllegalStateException> { SirenReleaseChecks.requireCompleteCentralPublication(graph) }
            for (path in graph) assertFailsWith<IllegalStateException> {
                SirenReleaseChecks.requireCompleteCentralPublication(graph - path, part)
            }
            assertFailsWith<IllegalStateException> {
                SirenReleaseChecks.requireCompleteCentralPublication(graph + full.getValue(SirenComponent.SDK), part)
            }
            val release = SirenReleaseChecks.validateVersion(runtime, runtime, "refs/heads/main", listOf("v1.1.0"), part)
            assertEquals("runtime-${part.id}-v0.1.0", release.tag)
            assertFailsWith<IllegalArgumentException> {
                SirenReleaseChecks.validateVersion(runtime, runtime, "refs/heads/main", listOf(release.tag), part)
            }
            val paths = SirenReleaseChecks.publicationPaths(runtime, part)
            assertEquals(if (part == SirenComponent.MOBILE) 48 else 10, paths.size)
            assertEquals(if (part == SirenComponent.MOBILE) 2 else 0, paths.count { it.endsWith("-cinterop-sherpaNative.klib") })
            assertTrue(paths.all { "/siren-runtime-${part.id}" in it })
            val calls = mutableListOf<String>()
            SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "token") { url, _ -> calls += url; 404 }
            assertEquals(paths.count { it.endsWith(".pom") } + 1, calls.size)
            assertTrue(calls.first().endsWith("/${release.tag}"))
            assertFailsWith<IllegalStateException> {
                SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "") { url, _ ->
                    if (url == calls.last()) 200 else 404
                }
            }
        }
        assertFailsWith<IllegalArgumentException> {
            SirenReleaseChecks.configuredVersion("sirenRuntimeVersion=0.1.0", "0.2.0", "sirenRuntimeVersion")
        }
    }

    @Test fun dirtyReleaseSourceIsRejected() {
        SirenReleaseChecks.requireCleanWorkspace("")
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.requireCleanWorkspace(" M siren/src/File.kt") }
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.requireCleanWorkspace("?? unreviewed.txt") }
    }

    @Test fun configuredVersionMustBeUnique() {
        assertEquals("0.1.0", SirenReleaseChecks.configuredVersion("# release\nsirenVersion=0.1.0\n"))
        assertEquals("0.1.1", SirenReleaseChecks.configuredVersion("sirenVersion=0.1.1", "0.1.1"))
        assertFailsWith<IllegalArgumentException> {
            SirenReleaseChecks.configuredVersion("sirenVersion=0.1.1", "0.1.0")
        }
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.configuredVersion("otherVersion=0.1.0") }
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.configuredVersion("sirenVersion=0.1.0\nsirenVersion=0.2.0") }
    }

    @Test fun localPreflightChecksBothPublicationFamiliesBeforeRequiringDetachedSignatures() {
        val repository = Files.createTempDirectory("siren-staging-check").toFile()
        try {
            val version = "0.1.1"
            val paths = SirenReleaseChecks.publicationPaths(version)
            val artifacts = paths.filterNot { it.endsWith(".asc") }
            fun verify(signed: Boolean) = SirenReleaseChecks.checkStagedFiles(repository, version, signed)
            artifacts.forEach { path ->
                repository.resolve(path).apply { parentFile.mkdirs() }.writeText("artifact")
            }
            assertEquals(54, verify(false).size)
            assertFailsWith<IllegalStateException> { verify(true) }
            val core = artifacts.single { it.endsWith("siren-core-android-$version.aar") }
            repository.resolve(core).writeText("")
            assertFailsWith<IllegalStateException> { verify(false) }
            repository.resolve(core).writeText("artifact")
            paths.filter { it.endsWith(".asc") }.forEach {
                repository.resolve(it).writeText("-----BEGIN PGP SIGNATURE-----\nfixture\n-----END PGP SIGNATURE-----\n")
            }
            assertEquals(paths, verify(true))
            repository.resolve("$core.asc").writeText("invalid")
            assertFailsWith<IllegalStateException> { verify(true) }
            repository.resolve(artifacts.first { it.endsWith("-metadata.jar") }).delete()
            assertFailsWith<IllegalStateException> { verify(false) }
        } finally {
            repository.deleteRecursively()
        }
    }

    @Test fun stableReleaseRequiresMainExactConfirmationAndForwardVersion() {
        fun validate(version: String = "0.1.0", confirmed: String = version, ref: String = "refs/heads/main", tags: List<String> = emptyList()) =
            SirenReleaseChecks.validateVersion(version, confirmed, ref, tags)
        assertEquals(SirenReleaseVersion("0.1.0", "v0.1.0", ""), validate())
        assertFailsWith<IllegalArgumentException> { validate(ref = "refs/heads/feature") }
        assertFailsWith<IllegalArgumentException> { validate(confirmed = "0.2.0") }
        assertFailsWith<IllegalArgumentException> { validate("0.1.0-SNAPSHOT") }
        assertFailsWith<IllegalArgumentException> { validate("00.1.0") }
        assertFailsWith<IllegalArgumentException> { validate(tags = listOf("v0.1.0")) }
        assertFailsWith<IllegalArgumentException> { validate(tags = listOf("v0.2.0")) }
        assertEquals("v0.10.0", validate("0.11.0", tags = listOf("v0.9.0", "v0.10.0")).previousTag)
    }

    @Test fun changelogSelectsOnlyOneFinalizedVersionSection() {
        assertEquals("- First release.", SirenReleaseChecks.changelogSection("# Changes\n## [0.1.0] - date\n- First release.\n## [0.0.1]\n- Old.", "0.1.0"))
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.changelogSection("## Unreleased\n- Work", "0.1.0") }
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.changelogSection("## 0.1.0\nTODO", "0.1.0") }
        assertFailsWith<IllegalArgumentException> { SirenReleaseChecks.changelogSection("## 0.1.0\n- A\n## 0.1.0\n- B", "0.1.0") }
    }

    @Test fun absenceGuardFailsClosedAndDoesNotSendGithubTokenToCentral() {
        val release = SirenReleaseVersion("0.1.0", "v0.1.0", "")
        val calls = mutableListOf<Pair<String, Map<String, String>>>()
        SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "test-token") { url, headers -> calls += url to headers; 404 }
        assertEquals("Bearer test-token", calls[0].second["Authorization"])
        assertTrue(calls[1].second.isEmpty())
        assertFailsWith<IllegalStateException> { SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "") { _, _ -> 200 } }
        assertFailsWith<IllegalStateException> { SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "") { _, _ -> 403 } }
        var call = 0
        assertFailsWith<IllegalStateException> { SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "") { _, _ -> if (++call == 1) 404 else 200 } }
        assertFailsWith<IOException> { SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", release, "") { _, _ -> throw IOException("offline") } }
    }

    @Test fun publicationDeliveryIncludesAllTargetsNativeClassifiersAndSignatures() {
        val paths = SirenReleaseChecks.publicationPaths("0.1.0")
        assertEquals(58, paths.size)
        assertEquals(paths.size, paths.distinct().size)
        assertEquals(2, paths.count { it.endsWith("-cinterop-sherpaNative.klib.asc") })
        assertEquals(5, paths.count { it.endsWith("-sources.jar.asc") })
        assertEquals(5, paths.count { it.endsWith("-javadoc.jar.asc") })
        assertEquals(5, paths.count { it.endsWith(".module.asc") })
        assertEquals(2, paths.count { it.endsWith("-metadata.jar.asc") })
        assertTrue(paths.any { "siren-android" in it && it.endsWith(".aar.asc") })
        assertTrue(SirenReleaseChecks.publicationStatus("0.1.0") { _, _ -> 200 }.values.all { it == 200 })
        assertTrue(SirenReleaseChecks.publicationStatus("0.1.0") { _, _ -> 404 }.values.all { it == 404 })
    }

    @Test fun splitSdkGuardsAllTenCoordinatesIncludingPartialPublication() {
        val version = SirenReleaseVersion("0.1.1", "v0.1.1", "v0.1.0")
        val calls = mutableListOf<String>()
        SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", version, "test-token") { url, headers ->
            if (url.endsWith(".pom")) {
                assertTrue(headers.isEmpty())
                calls += url
            }
            404
        }
        val paths = SirenReleaseChecks.publicationPaths(version.version)
        assertEquals(108, paths.size)
        assertEquals(paths.size, paths.distinct().size)
        assertEquals(10, calls.size)
        assertEquals(10, paths.count { it.endsWith(".module.asc") })
        assertEquals(4, paths.count { it.endsWith("-metadata.jar.asc") })
        assertTrue(paths.none { "cinterop" in it || "siren-runtime" in it })
        assertTrue(paths.none { "siren-core" in it && "cinterop" in it })
        assertTrue(paths.filter { it.endsWith(".pom") }.all { path -> calls.any { it.endsWith(path) } })
        for (status in listOf(200, 403)) {
            assertFailsWith<IllegalStateException> {
                SirenReleaseChecks.requireUnpublished("Debanshu777/Siren", version, "") { url, _ ->
                    if ("/siren-core-iosarm64/" in url) status else 404
                }
            }
        }
    }

    @Test fun centralConsumerHasNoStagingRepositoryAndRefreshesRemoteResolution() {
        val wrapper = File("/tmp/consumer/gradlew")
        val models = File("/tmp/consumer/models")
        val central = SirenConsumerInvocation.arguments(wrapper, null, "0.1.0", models)
        assertTrue("-PsirenCentralOnly=true" in central)
        assertTrue("--refresh-dependencies" in central)
        assertFalse("--offline" in central)
        assertFalse(central.any { it.startsWith("-PsirenRepository=") })
        val staged = SirenConsumerInvocation.arguments(wrapper, File("/tmp/repository"), "0.1.0", models)
        assertTrue("-PsirenCentralOnly=false" in staged)
        assertFalse("--offline" in staged)
        assertFalse("--refresh-dependencies" in staged)
        assertTrue("-PsirenRepository=/tmp/repository" in staged)
        assertTrue("-Pnative=true" in central)
        val provider = SirenConsumerInvocation.arguments(wrapper, File("/tmp/repository"), "0.1.1", null, offline = true)
        assertTrue("--offline" in provider)
        assertTrue("-PsirenCentralOnly=false" in provider)
        assertTrue(provider.none { it.startsWith("-Pnative") || it.startsWith("-PmodelsDir") })
        val centralProvider = SirenConsumerInvocation.arguments(wrapper, null, "0.1.1", null)
        assertTrue("-PsirenCentralOnly=true" in centralProvider)
        assertTrue("--refresh-dependencies" in centralProvider)
        assertTrue(centralProvider.none { it.startsWith("-PsirenRepository=") || it.startsWith("-PmodelsDir") })
        val offlineStaged = SirenConsumerInvocation.arguments(wrapper, File("/tmp/repository"), "0.1.0", models, offline = true)
        assertTrue("--offline" in offlineStaged)
        assertTrue("-PsirenRepository=/tmp/repository" in offlineStaged)
        assertFailsWith<IllegalArgumentException> {
            SirenConsumerInvocation.arguments(wrapper, null, "0.1.0", models, offline = true)
        }
    }

    @Test fun relocatedConsumerSeesOnlyItsOwnVersionAndPublicationFamilies() {
        val root = Files.createTempDirectory("siren-relocation-check").toFile()
        try {
            val source = root.resolve("source")
            val version = "0.1.1"
            val inventory = SirenReleaseChecks.publicationPaths(version) +
                SirenReleaseChecks.publicationPaths("0.1.0", SirenComponent.MOBILE) +
                SirenReleaseChecks.publicationPaths("0.1.0", SirenComponent.DESKTOP)
            for (path in inventory + SirenReleaseChecks.publicationPaths("0.1.0") + listOf(
                "io/github/debanshu777/siren-core-jvm/0.2.0/siren-core-jvm-0.2.0.jar",
                "io/github/debanshu777/siren-core-unrelated/0.1.1/unrelated.jar",
                "io/github/debanshu777/siren-models-gradle-plugin/0.1.1/plugin.jar",
                "io/github/debanshu777/siren/maven-metadata.xml",
            )) {
                source.resolve(path).apply { parentFile.mkdirs() }.writeText("staged")
            }
            fun copy(name: String, providerOnly: Boolean, appleTargets: Boolean): Set<String> {
                val destination = root.resolve(name)
                SirenConsumerInvocation.copyStagedModules(source, destination, version, providerOnly, appleTargets, runtimeVersion = if (providerOnly) null else "0.1.0")
                return destination.walkTopDown().filter { it.isFile }
                    .map { it.relativeTo(destination).invariantSeparatorsPath }.toSet()
            }
            assertEquals(inventory.toSet(), copy("full", providerOnly = false, appleTargets = true))
            val core = inventory.filter { "/siren-core" in it && "-ios" !in it }
            assertEquals(core.toSet(), copy("provider", providerOnly = true, appleTargets = false))
            source.resolve("io/github/debanshu777/siren-jvm/$version").deleteRecursively()
            assertFailsWith<IllegalStateException> { copy("missing", providerOnly = false, appleTargets = false) }
            assertEquals(core.toSet(), copy("still-core", providerOnly = true, appleTargets = false))
            assertFailsWith<IllegalArgumentException> {
                SirenConsumerInvocation.copyStagedModules(source, root.resolve("invalid"), "..", true, false)
            }
        } finally {
            root.deleteRecursively()
        }
    }
}
