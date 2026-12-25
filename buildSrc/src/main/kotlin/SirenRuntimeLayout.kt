import com.google.gson.JsonParser
import org.w3c.dom.Element
import java.io.File
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Verify the files Maven consumers will see, independently of the source-project classpath. */
object SirenRuntimeLayout {
    private const val group = "io.github.debanshu777"
    private const val mobile = "siren-runtime-mobile"
    private const val desktop = "siren-runtime-desktop"
    private const val wrapper = "com/k2fsa/sherpa/onnx/"
    private val models = Regex("""(?:^|/)models/|\.(?:onnx|gguf|safetensors|tflite)$""", RegexOption.IGNORE_CASE)
    private val native = Regex("""(?:^|/)(?:included|jni|native)/|\.(?:so|dylib|dll|a|bc|klib|aar|jar)$""")

    // File presence, versions, signatures and the Android JNI bytes have dedicated checks.
    fun verify(repo: File, files: List<String>, component: SirenComponent, runtimeVersion: String) {
        require(files.isNotEmpty() && runtimeVersion.isNotBlank())
        for (path in files) {
            val file = repo.resolve(path)
            when (file.extension) {
                "pom", "module" -> if (component == SirenComponent.SDK) verifyDependencies(file, runtimeVersion)
                "jar", "aar", "klib" -> ZipFile(file).use { zip ->
                    val entries = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList()
                    check(entries.distinct().size == entries.size) { "Duplicate ZIP entries in ${file.name}" }
                    entries.forEach { check(!models.containsMatchIn(it)) { "Unexpected model in ${file.name}: $it" } }
                    when {
                        component == SirenComponent.SDK -> verifySdkArchive(file, zip, entries)
                        component == SirenComponent.DESKTOP &&
                            !file.name.endsWith("-sources.jar") && !file.name.endsWith("-javadoc.jar") -> {
                            check(file.name == "$desktop-$runtimeVersion.jar") { "Unexpected desktop runtime: ${file.name}" }
                            verifyDesktop(zip, entries)
                        }
                        component == SirenComponent.MOBILE && file.name.endsWith("-cinterop-sherpaNative.klib") ->
                            verifyApple(file, zip)
                    }
                }
            }
        }
    }

    private fun verifySdkArchive(file: File, zip: ZipFile, entries: List<String>) {
        fun checkEntry(name: String) {
            check(!native.containsMatchIn(name) && !name.startsWith(wrapper) &&
                "-cinterop-" !in name && !models.containsMatchIn(name)) {
                "Runtime payload in ${file.name}: $name"
            }
        }
        check("-cinterop-" !in file.name) { "SDK exposes a runtime classifier: ${file.name}" }
        for (name in entries) {
            if (file.extension == "aar" && name == "classes.jar") {
                ZipInputStream(zip.getInputStream(zip.getEntry(name))).use { jar ->
                    while (true) {
                        val entry = jar.nextEntry ?: break
                        if (!entry.isDirectory) checkEntry(entry.name)
                    }
                }
            } else checkEntry(name)
        }
    }

    private fun verifyDependencies(file: File, version: String) {
        val module = file.parentFile.parentFile.name
        val core = module.startsWith("siren-core")
        val runtime = if (module == "siren-jvm") desktop else mobile
        val apple = module.startsWith("siren-ios")
        // A POM depends on the actual platform coordinate. Gradle metadata selects it via the root.
        if (file.extension == "pom") {
            val document = DocumentBuilderFactory.newInstance().apply {
                setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            }.newDocumentBuilder().parse(file)
            val nodes = document.getElementsByTagName("dependency")
            val pins = (0 until nodes.length).mapNotNull { index ->
                val dep = nodes.item(index) as Element
                fun field(name: String) = dep.getElementsByTagName(name).item(0)?.textContent?.trim()
                // Core's non-pulling version constraints live under dependencyManagement.
                if (dep.parentNode.parentNode != document.documentElement || field("groupId") != group) return@mapNotNull null
                val id = field("artifactId") ?: error("Missing artifact ID in ${file.name}")
                if (!core && !id.startsWith("siren-runtime-")) return@mapNotNull null
                check(field("optional") != "true" && field("scope") == if (apple) "compile" else "runtime") {
                    "Incorrect runtime scope in ${file.name}"
                }
                id to field("version")
            }
            val target = if (runtime == desktop) desktop else mobile + module.removePrefix("siren")
            check(pins == (if (core) emptyList() else listOf(target to version))) { "Unexpected runtime pins in ${file.name}: $pins" }
            return
        }

        val usage = when {
            apple -> "kotlin-api"
            module == "siren" -> "kotlin-metadata"
            else -> "java-runtime"
        }
        val variants = file.reader().use { JsonParser.parseReader(it).asJsonObject.getAsJsonArray("variants") }
        var found = false
        for (item in variants) {
            val variant = item.asJsonObject
            val attributes = variant.getAsJsonObject("attributes")
            val required = !core && !variant.has("available-at") && attributes["org.gradle.category"]?.asString == "library" &&
                attributes["org.gradle.usage"]?.asString == usage
            if (required) found = true
            val pins = variant.getAsJsonArray("dependencies")?.map { it.asJsonObject }.orEmpty()
                .filter { it["group"].asString == group && (core || it["module"].asString.startsWith("siren-runtime-")) }
            check((!required || pins.size == 1) && pins.all {
                !core && it["module"].asString == runtime && it["version"].asJsonObject["requires"]?.asString == version
            }) { "Unexpected runtime dependency in ${file.name} variant ${variant["name"]}" }
        }
        check(core || found) { "Missing $usage variant in ${file.name}" }
    }

    private fun ZipFile.requireEntry(path: String) {
        check((getEntry(path)?.size ?: 0) > 0) { "Missing or empty $path in $name" }
    }

    private fun verifyNotices(zip: ZipFile, prefix: String) {
        val audit = prefix + "META-INF/siren/native-redistribution-audit.json"
        zip.requireEntry(audit)
        zip.requireEntry(prefix + NativeRedistributionNotices.sourceAvailabilityPath)
        val inventory = zip.getInputStream(zip.getEntry(audit)).bufferedReader().use { JsonParser.parseReader(it).asJsonObject }
        val notices = inventory.getAsJsonArray("notices")
        check(inventory["status"].asString == "complete" && notices.size() > 0) { "Incomplete notice inventory in ${zip.name}" }
        for (notice in notices.map { it.asJsonObject }) {
            val path = prefix + notice["destination"].asString
            zip.requireEntry(path)
            check(zip.getEntry(path).size == notice["bytes"].asLong) { "Notice length mismatch for $path in ${zip.name}" }
        }
    }

    private fun verifyDesktop(zip: ZipFile, entries: List<String>) {
        listOf("LibraryLoader", "OfflineRecognizer", "OfflineTts").forEach { zip.requireEntry("$wrapper$it.class") }
        zip.requireEntry("META-INF/siren/jvm-runtime-provenance.txt")
        verifyNotices(zip, "")
        val root = "sherpa-onnx/native/"
        val expected = setOf("linux-aarch64", "linux-x64", "osx-aarch64", "osx-x64", "win-arm64", "win-x64").flatMap { os ->
            val libraries = when {
                os.startsWith("win-") -> listOf("onnxruntime.dll", "sherpa-onnx-jni.dll")
                os.startsWith("osx-") -> listOf("libonnxruntime.dylib", "libsherpa-onnx-jni.dylib")
                else -> listOf("libonnxruntime.so", "libsherpa-onnx-jni.so")
            }
            libraries.map { "$root$os/$it" }
        }.toSet()
        expected.forEach { zip.requireEntry(it) }
        check(entries.filter { it.startsWith(root) }.toSet() == expected) { "Unexpected desktop payload in ${zip.name}" }
    }

    private fun verifyApple(file: File, zip: ZipFile) {
        val target = if ("-iossimulatorarm64-" in file.name) "ios_simulator_arm64" else "ios_arm64"
        val root = "default/targets/$target/"
        zip.requireEntry(root + "included/libSherpaOnnxC.a")
        zip.requireEntry(root + "included/libonnxruntime.a")
        zip.requireEntry(root + "native/cstubs.bc")
        verifyNotices(zip, "default/resources/")
        if (target == "ios_simulator_arm64") SirenSimulatorArchives.verifyKlib(file)
    }
}
