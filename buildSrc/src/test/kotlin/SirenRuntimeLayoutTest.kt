import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertFailsWith

class SirenRuntimeLayoutTest {
    private fun stage(block: File.() -> Unit) {
        val repo = Files.createTempDirectory("siren-layout").toFile()
        try { repo.block() } finally { repo.deleteRecursively() }
    }

    private fun File.verify(path: String, bytes: ByteArray, component: SirenComponent = SirenComponent.SDK) {
        resolve(path).apply { parentFile.mkdirs() }.writeBytes(bytes)
        SirenRuntimeLayout.verify(this, listOf(path), component, "0.1.0")
    }

    private fun archive(entries: Map<String, String>, classes: ByteArray? = null): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, value) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(value.toByteArray())
                zip.closeEntry()
            }
            if (classes != null) {
                zip.putNextEntry(ZipEntry("classes.jar"))
                zip.write(classes)
            }
        }
        return bytes.toByteArray()
    }

    @Test fun wrapperInAarAndNativePayloadsInSdkArchivesFail() = stage {
        val aar = "siren-android/0.1.1/siren-android-0.1.1.aar"
        val wrapper = "com/k2fsa/sherpa/onnx/OfflineTts.class"
        verify(aar, archive(emptyMap(), archive(mapOf("io/github/debanshu/siren/Engine.class" to "ok"))))
        assertFailsWith<IllegalStateException> { verify(aar, archive(emptyMap(), archive(mapOf(wrapper to "bad")))) }
        for (path in listOf("jni/arm64-v8a/libonnx_speech.so", "default/targets/ios_arm64/included/libSherpaOnnxC.a",
            "libs/sherpa.jar", "weights.onnx", wrapper)) {
            assertFailsWith<IllegalStateException> { verify(aar, archive(mapOf(path to "bad"))) }
        }
        assertFailsWith<IllegalStateException> { verify("sdk-cinterop-sherpaNative.klib", archive(emptyMap())) }
    }

    @Test fun platformMetadataPinsTheRightRuntimeAndScope() = stage {
        fun dependency(id: String, scope: String) = """<dependency><groupId>io.github.debanshu777</groupId>
            <artifactId>$id</artifactId><version>0.1.0</version><scope>$scope</scope></dependency>"""
        fun pom(body: String) = "<project><dependencies>$body</dependencies></project>"
        fun metadata(id: String, usage: String) = """{"variants":[{"attributes":{"org.gradle.usage":"$usage",
            "org.gradle.category":"library"},"dependencies":[{"group":"io.github.debanshu777","module":"$id",
            "version":{"requires":"0.1.0"}}]}]}"""
        for (platform in listOf("jvm", "android", "iosarm64", "iossimulatorarm64")) {
            val prefix = "siren-$platform/0.1.1/siren-$platform-0.1.1"
            val id = if (platform == "jvm") "siren-runtime-desktop" else "siren-runtime-mobile"
            val target = if (platform == "jvm") id else "$id-$platform"
            val apple = platform.startsWith("ios")
            val pom = pom(dependency(target, if (apple) "compile" else "runtime"))
            val module = metadata(id, if (apple) "kotlin-api" else "java-runtime")
            verify("$prefix.pom", pom.toByteArray())
            verify("$prefix.module", module.toByteArray())
            for ((suffix, original) in mapOf("pom" to pom, "module" to module)) {
                for (invalid in listOf(original.replace("0.1.0", "0.1.9"), original.replace(id, "siren-runtime-other"))) {
                    assertFailsWith<IllegalStateException> { verify("$prefix.$suffix", invalid.toByteArray()) }
                }
            }
        }
        val core = "siren-core-jvm/0.1.1/siren-core-jvm-0.1.1"
        val constraint = "<dependencyManagement><dependencies>${dependency("siren", "compile")}</dependencies></dependencyManagement>"
        verify("$core.pom", "<project>$constraint</project>".toByteArray())
        assertFailsWith<IllegalStateException> { verify("$core.pom", pom(dependency("siren", "runtime")).toByteArray()) }
        assertFailsWith<IllegalStateException> { verify("$core.module", metadata("siren-runtime-desktop", "java-runtime").toByteArray()) }
    }

    private fun notices(prefix: String) = mapOf(
        "${prefix}META-INF/siren/native-redistribution-audit.json" to
            """{"status":"complete","notices":[{"destination":"META-INF/siren/licenses/test","bytes":1}]}""",
        "${prefix}META-INF/siren/licenses/test" to "x",
        "${prefix}META-INF/siren/SOURCE-AVAILABILITY.txt" to "source",
    )

    @Test fun desktopRequiresAllPlatformsAndWrapperClassesWithoutModels() = stage {
        val entries = notices("").toMutableMap()
        entries["META-INF/siren/jvm-runtime-provenance.txt"] = "source"
        for (type in listOf("LibraryLoader", "OfflineTts", "OfflineRecognizer")) {
            entries["com/k2fsa/sherpa/onnx/$type.class"] = "java"
        }
        for (os in listOf("linux", "osx", "win")) {
            val ext = mapOf("linux" to "so", "osx" to "dylib", "win" to "dll").getValue(os)
            val prefix = if (os == "win") "" else "lib"
            for (arch in listOf("x64", if (os == "win") "arm64" else "aarch64")) {
                for (lib in listOf("onnxruntime", "sherpa-onnx-jni")) {
                    entries["sherpa-onnx/native/$os-$arch/$prefix$lib.$ext"] = "jni"
                }
            }
        }
        fun check(contents: Map<String, String>) = verify("siren-runtime-desktop-0.1.0.jar", archive(contents), SirenComponent.DESKTOP)
        check(entries)
        for (removed in listOf("sherpa-onnx/native/win-arm64/onnxruntime.dll", "com/k2fsa/sherpa/onnx/OfflineTts.class",
            "META-INF/siren/licenses/test")) {
            assertFailsWith<IllegalStateException> { check(entries - removed) }
        }
        assertFailsWith<IllegalStateException> { check(entries + ("models/demo.onnx" to "model")) }
    }

    @Test fun appleCinteropRequiresTargetArchivesStubsAndNotices() = stage {
        val base = "default/targets/ios_arm64/"
        val archives = listOf("included/libSherpaOnnxC.a", "included/libonnxruntime.a", "native/cstubs.bc")
            .associate { base + it to "binary" }
        val entries = archives + notices("default/resources/")
        fun check(content: Map<String, String>, platform: String = "iosarm64") =
            verify("siren-runtime-mobile-$platform-0.1.0-cinterop-sherpaNative.klib", archive(content), SirenComponent.MOBILE)
        check(entries)
        assertFailsWith<IllegalStateException> { check(entries, "iossimulatorarm64") }
        val fakeSimulator = entries.mapKeys { it.key.replace("ios_arm64", "ios_simulator_arm64") }
        assertFailsWith<IllegalArgumentException> { check(fakeSimulator, "iossimulatorarm64") }
        for (key in archives.keys) assertFailsWith<IllegalStateException> { check(entries - key) }
        assertFailsWith<IllegalStateException> { check(archives) }
    }
}
