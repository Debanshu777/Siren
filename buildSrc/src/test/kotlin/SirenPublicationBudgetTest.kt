import java.io.File
import java.nio.file.Files
import kotlin.test.*

class SirenPublicationBudgetTest {
    private fun inRepository(block: (File) -> Unit) {
        val repository = Files.createTempDirectory("siren-publication-budget").toFile()
        try {
            block(repository)
        } finally {
            repository.deleteRecursively()
        }
    }

    private fun File.stage(module: String, extension: String, bytes: Int, version: String = "0.1.0"): String {
        val path = "io/github/debanshu777/$module/$version/$module-$version.$extension"
        resolve(path).apply { parentFile.mkdirs() }.writeBytes(ByteArray(bytes))
        return path
    }

    @Test fun signedFilesIncludeActualChecksumsAndReserveMissingSignatureSidecars() = inRepository { repo ->
        val aar = repo.stage("siren-runtime-mobile-android", "aar", 5)
        val signature = repo.stage("siren-runtime-mobile-android", "aar.asc", 3)
        for ((suffix, bytes) in mapOf("md5" to 32, "sha1" to 40, "sha256" to 64, "sha512" to 128)) {
            repo.resolve("$aar.$suffix").writeText("a".repeat(bytes))
        }
        val measured = SirenPublicationBudget.measure(repo, listOf(aar, signature))
        assertEquals(272L, measured.actualBytes)
        assertEquals(6, measured.fileCount)
        assertEquals(10, measured.expectedFileCount)
        assertEquals(272L, measured.allowanceBytes)
        assertEquals(544L, measured.budgetedBytes)
        assertEquals(544L, measured.families.getValue("siren-runtime-mobile").budgetedBytes)
        assertTrue(measured.underLimit)

        // A present sidecar replaces the estimate and must not be counted twice.
        repo.resolve("$signature.sha256").writeText("b".repeat(64))
        val updated = SirenPublicationBudget.measure(repo, listOf(aar, signature))
        assertEquals(336L, updated.actualBytes)
        assertEquals(7, updated.fileCount)
        assertEquals(206L, updated.allowanceBytes)
        assertEquals(542L, updated.budgetedBytes)
    }

    @Test fun sdkOnlyAndCombinedRunsCountOnlyTheRequestedInventory() = inRepository { repo ->
        val sdk = repo.stage("siren", "pom", 1, "0.1.1")
        val sdkJvm = repo.stage("siren-jvm", "jar", 2, "0.1.1")
        val core = repo.stage("siren-core-iosarm64", "klib", 4, "0.1.1")
        val desktop = repo.stage("siren-runtime-desktop", "jar", 8)
        val mobile = repo.stage("siren-runtime-mobile-iossimulatorarm64", "klib", 16)
        repo.stage("siren-jvm", "jar", 100) // Previous SDK version.
        repo.stage("siren-jvm", "jar.asc", 100, "0.1.1") // Previous signed run.
        val sdkOnly = listOf(sdk, sdkJvm, core)
        val update = SirenPublicationBudget.measure(repo, sdkOnly)
        assertEquals(7L, update.actualBytes)
        assertEquals(setOf("siren", "siren-core"), update.families.keys)
        val combined = SirenPublicationBudget.measure(repo, sdkOnly + desktop + mobile)
        assertEquals(31L, combined.actualBytes)
        assertEquals(5, combined.fileCount)
        assertEquals(25, combined.expectedFileCount)
        assertEquals(3L, combined.families.getValue("siren").actualBytes)
        assertEquals(4L, combined.families.getValue("siren-core").actualBytes)
        assertEquals(8L, combined.families.getValue("siren-runtime-desktop").actualBytes)
        assertEquals(16L, combined.families.getValue("siren-runtime-mobile").actualBytes)
        assertEquals(31L + 5 * 272, combined.budgetedBytes)
    }

    @Test fun releaseInventoriesAndBudgetAgreeOnAllPlatformClassifiers() = inRepository { repo ->
        for (component in SirenComponent.entries) {
            val version = if (component == SirenComponent.SDK) "0.1.1" else "0.1.0"
            val paths = SirenReleaseChecks.publicationPaths(version, component)
            for (path in paths) {
                repo.resolve(path).apply { parentFile.mkdirs() }.writeText("x")
            }
            val totals = SirenPublicationBudget.measure(repo, paths)
            assertEquals(component.projects.toSet(), totals.families.keys)
            assertEquals(paths.size, totals.fileCount)
            assertEquals(paths.size * 5, totals.expectedFileCount)
            assertEquals(paths.size * 273L, totals.budgetedBytes)
        }
    }

    @Test fun inputsCannotDoubleCountOrEscapeTheRepository() = inRepository { repo ->
        val jar = repo.stage("siren-jvm", "jar", 1)
        for (inventory in listOf(emptyList(), listOf(jar, jar), listOf("$jar.sha1"), listOf("../$jar"),
            listOf(repo.resolve(jar).absolutePath))) {
            assertFailsWith<IllegalArgumentException> { SirenPublicationBudget.measure(repo, inventory) }
        }
        val sidecar = repo.resolve("$jar.md5")
        sidecar.mkdir()
        assertFailsWith<IllegalStateException> { SirenPublicationBudget.measure(repo, listOf(jar)) }
        sidecar.delete()
        Files.createSymbolicLink(sidecar.toPath(), repo.resolve(jar).toPath())
        assertFailsWith<IllegalStateException> { SirenPublicationBudget.measure(repo, listOf(jar)) }
        sidecar.delete()
        repo.resolve(jar).delete()
        assertFailsWith<IllegalStateException> { SirenPublicationBudget.measure(repo, listOf(jar)) }
    }

    @Test fun monthlyUsageMustStayStrictlyBelowEightyDecimalMegabytes() {
        assertEquals(79_999_999L, SirenPublicationBudget.requireWithinLimit(60_000_000L, 19_999_999L))
        for ((planned, used) in listOf(80_000_000L to 0L, 5L to 79_999_995L, 0L to 80_000_001L, Long.MAX_VALUE to Long.MAX_VALUE)) {
            assertFailsWith<IllegalStateException> { SirenPublicationBudget.requireWithinLimit(planned, used) }
        }
        assertFailsWith<IllegalArgumentException> { SirenPublicationBudget.requireWithinLimit(1L, -1L) }
        assertFailsWith<IllegalArgumentException> { SirenPublicationBudget.requireWithinLimit(-1L, 0L) }
        assertFalse(SirenPublicationBudget.Totals(79_999_999L, 1, 2, 1L).underLimit)
        assertFailsWith<ArithmeticException> { SirenPublicationBudget.Totals(Long.MAX_VALUE, 1, 2, 1L) }
    }
}
