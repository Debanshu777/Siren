import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SirenRuntimeConsumerTest {
    @Test fun runtimeIsPinnedIndependentlyAndStagedOnlyWhenRequested() {
        val workspace = Files.createTempDirectory("siren-runtime-consumer").toFile()
        try {
            val source = workspace.resolve("staging")
            val group = "io/github/debanshu777"
            val sdk = listOf("siren", "siren-core").flatMap { root -> listOf(root, "$root-jvm", "$root-android") }
            val runtimes = listOf("siren-runtime-desktop", "siren-runtime-mobile", "siren-runtime-mobile-android")
            fun artifact(module: String, version: String) = "$group/$module/$version/$module-$version.pom"
            for (module in sdk + runtimes + "siren-runtime-mobile-iosarm64") {
                for (version in listOf("0.1.0", "0.1.9", "2.0.1")) {
                    source.resolve(artifact(module, version)).apply { parentFile.mkdirs() }.writeText(module)
                }
            }
            fun copy(name: String, runtime: String?, public: Boolean = false, version: String = "0.1.9"): Set<String> {
                val target = workspace.resolve(name)
                SirenConsumerInvocation.copyStagedModules(source, target, version,
                    providerOnly = false, appleTargets = false, runtimeVersion = runtime, useCentralRuntime = public)
                return target.walkTopDown().filter { it.isFile }.map { it.relativeTo(target).invariantSeparatorsPath }.toSet()
            }
            val sdkOnly = sdk.map { artifact(it, "0.1.9") }.toSet()
            assertEquals(sdkOnly + runtimes.map { artifact(it, "2.0.1") }, copy("local", "2.0.1"))
            assertEquals(sdkOnly, copy("prerelease", "2.0.1", public = true))
            assertEquals(sdk.take(3).map { artifact(it, "0.1.0") }.toSet(), copy("monolith", null, version = "0.1.0"))
            assertFailsWith<IllegalArgumentException> { copy("missingPin", null) }
            assertFailsWith<IllegalArgumentException> { copy("path", "../2.0.1") }
            assertFailsWith<IllegalStateException> { copy("missingVersion", "2.0.2") }
            source.resolve("$group/siren-runtime-mobile-android/2.0.1").deleteRecursively()
            assertFailsWith<IllegalStateException> { copy("incomplete", "2.0.1") }
            assertEquals(sdkOnly, copy("publicOnly", "2.0.1", public = true))
        } finally {
            workspace.deleteRecursively()
        }
    }

    @Test fun publicRuntimeCheckAlwaysRefreshesAndRefusesOfflineOrProviderOnly() {
        val wrapper = File("gradlew")
        val staging = File("staged")
        val models = File("models")
        fun invocation(repository: File? = staging, fixtures: File? = models, offline: Boolean = false) =
            SirenConsumerInvocation.arguments(wrapper, repository, "0.1.9", fixtures, offline,
                runtimeVersion = "2.0.1", useCentralRuntime = true)
        val publicRuntime = invocation()
        assertTrue("--refresh-dependencies" in publicRuntime)
        assertTrue("-PsirenRuntimeFromCentral=true" in publicRuntime)
        assertTrue("-PsirenRuntimeVersion=2.0.1" in publicRuntime)
        assertTrue("-PsirenRepository=${staging.absolutePath}" in publicRuntime)
        assertTrue("-PsirenCentralOnly=false" in publicRuntime)
        assertFalse("--offline" in publicRuntime)
        assertFailsWith<IllegalArgumentException> { invocation(offline = true) }
        assertFailsWith<IllegalArgumentException> { invocation(repository = null) }
        assertFailsWith<IllegalArgumentException> { invocation(fixtures = null) }
        val local = SirenConsumerInvocation.arguments(wrapper, staging, "0.1.9", models,
            offline = true, runtimeVersion = "2.0.1")
        assertTrue("-PsirenRuntimeFromCentral=false" in local)
        assertTrue("--offline" in local)
        assertFalse("--refresh-dependencies" in local)
    }
}
