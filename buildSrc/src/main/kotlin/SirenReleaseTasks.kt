import com.google.gson.GsonBuilder
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.*
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Each entry is one independently published and tagged Central deployment. */
enum class SirenComponent(val id: String, val title: String, val tagPrefix: String, val versionKey: String) {
    SDK("sdk", "Siren", "v", "sirenVersion"),
    MOBILE("mobile", "Siren Mobile Runtime", "runtime-mobile-v", "sirenRuntimeVersion"),
    DESKTOP("desktop", "Siren Desktop Runtime", "runtime-desktop-v", "sirenRuntimeVersion");

    val projects: List<String> get() = when (this) {
        SDK -> listOf("siren-core", "siren")
        MOBILE, DESKTOP -> listOf("siren-runtime-$id")
    }

    val targets: List<String> get() = when (this) {
        SDK -> listOf("KotlinMultiplatform", "Android", "Jvm", "IosArm64", "IosSimulatorArm64")
        MOBILE -> listOf("KotlinMultiplatform", "Android", "IosArm64", "IosSimulatorArm64")
        DESKTOP -> listOf("Maven")
    }

    companion object {
        fun fromId(value: String): SirenComponent = entries.singleOrNull { it.id == value }
            ?: error("Unknown Siren release component: $value")
    }
}

data class SirenReleaseVersion(
    val version: String, val tag: String, val previousTag: String,
    val component: SirenComponent = SirenComponent.SDK,
)

/** Pure guards are shared by the release task and offline regression tests. */
object SirenReleaseChecks {
    private val stable = Regex("(0|[1-9]\\d*)\\.(0|[1-9]\\d*)\\.(0|[1-9]\\d*)")
    private const val central = "https://repo.maven.apache.org/maven2"
    private const val groupPath = "io/github/debanshu777"

    fun configuredVersion(properties: String, publicationVersion: String? = null, key: String = "sirenVersion"): String {
        val entries = properties.lineSequence().map(String::trim)
            .mapNotNull { Regex("${Regex.escape(key)}\\s*=\\s*(\\S+)").matchEntire(it)?.groupValues?.get(1) }.toList()
        require(entries.size == 1) { "gradle.properties must contain exactly one $key" }
        require(publicationVersion == null || entries.single() == publicationVersion) {
            "The Gradle publication version must match the checked-in $key"
        }
        return entries.single()
    }

    fun requireCleanWorkspace(status: String) {
        require(status.isBlank()) { "Release checkout must be clean; commit the reviewed source before releasing" }
    }

    /** Vanniktech registers each project's repository in a shared deployment during preparation. */
    fun requireCompleteCentralPublication(tasks: Set<String>, selected: SirenComponent = SirenComponent.SDK) {
        val entryPoints = setOf(
            "prepareMavenCentralPublishing", "enableAutomaticMavenCentralPublishing",
            "publishToMavenCentral", "publishAndReleaseToMavenCentral",
        )
        val requested = SirenComponent.entries.filter { component ->
            tasks.any { path ->
                component.projects.any { path.startsWith(":$it:") } &&
                    (path.endsWith("ToMavenCentralRepository") || path.substringAfterLast(':') in entryPoints)
            }
        }
        if (requested.isEmpty()) return
        check(requested == listOf(selected)) {
            "Wrong or mixed Central deployment. Select one release component and publish only its projects."
        }
        val required = selected.projects.flatMap { name ->
            listOf(":$name:prepareMavenCentralPublishing") +
                selected.targets.map { ":${name}:publish${it}PublicationToMavenCentralRepository" }
        }
        val missing = required.filterNot { it in tasks }
        check(missing.isEmpty()) {
            "Partial Siren Central deployment refused. Missing tasks: ${missing.joinToString()}"
        }
    }

    private fun compare(left: String, right: String): Int {
        left.split('.').zip(right.split('.')).forEach { (a, b) ->
            val comparison = a.toBigInteger().compareTo(b.toBigInteger())
            if (comparison != 0) return comparison
        }
        return 0
    }

    fun validateVersion(configured: String, confirmed: String, ref: String, tags: List<String>,
        component: SirenComponent = SirenComponent.SDK): SirenReleaseVersion {
        val prefix = component.tagPrefix
        require(ref == "refs/heads/main") { "Release dispatch must use the main branch" }
        require(stable.matches(configured)) { "sirenVersion must be a stable three-component version" }
        require(confirmed == configured) { "confirmVersion must exactly match configured sirenVersion" }
        val previous = tags.filter { it.startsWith(prefix) && stable.matches(it.removePrefix(prefix)) }
            .maxWithOrNull { a, b -> compare(a.removePrefix(prefix), b.removePrefix(prefix)) }.orEmpty()
        require(previous.isEmpty() || compare(configured, previous.removePrefix(prefix)) > 0) {
            "Version must be newer than the existing stable tag $previous"
        }
        return SirenReleaseVersion(configured, "$prefix$configured", previous, component)
    }

    fun changelogSection(markdown: String, version: String): String {
        val lines = markdown.lines()
        val heading = Regex("^##\\s+\\[?${Regex.escape(version)}\\]?(?:\\s|$)")
        val starts = lines.indices.filter { heading.containsMatchIn(lines[it]) }
        require(starts.size == 1) { "CHANGELOG.md needs exactly one curated $version section" }
        val start = starts.single()
        val end = ((start + 1)..lines.lastIndex).firstOrNull { Regex("^##\\s").containsMatchIn(lines[it]) } ?: lines.size
        val section = lines.subList(start + 1, end).joinToString("\n").trim()
        require(section.isNotBlank() && !Regex("\\b(TODO|TBD)\\b").containsMatchIn(section)) {
            "Release notes must be nonempty and finalized"
        }
        return section
    }

    fun requireUnpublished(repository: String, release: SirenReleaseVersion, token: String,
        status: (String, Map<String, String>) -> Int = ::httpStatus) {
        require(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+").matches(repository)) { "Invalid GitHub repository" }
        val headers = mutableMapOf("Accept" to "application/vnd.github+json")
        if (token.isNotEmpty()) headers["Authorization"] = "Bearer $token"
        val tagStatus = status("https://api.github.com/repos/$repository/git/ref/tags/${release.tag}", headers)
        check(tagStatus == 404) {
            if (tagStatus == 200) "${release.tag} already exists" else "Cannot verify GitHub tag absence (HTTP $tagStatus)"
        }
        publications(release.version, release.component).forEach { (module, _) ->
            val pomStatus = status("$central/$groupPath/$module/${release.version}/$module-${release.version}.pom", emptyMap())
            check(pomStatus == 404) {
                if (pomStatus == 200) "$module:${release.version} already exists on Maven Central"
                else "Cannot verify Maven Central absence for $module (HTTP $pomStatus)"
            }
        }
    }

    private fun publications(version: String, component: SirenComponent): List<Pair<String, String>> {
        if (component == SirenComponent.DESKTOP) return listOf("siren-runtime-desktop" to "jar")
        if (component == SirenComponent.MOBILE) return listOf(
            "siren-runtime-mobile" to "jar", "siren-runtime-mobile-android" to "aar",
            "siren-runtime-mobile-iosarm64" to "klib", "siren-runtime-mobile-iossimulatorarm64" to "klib",
        )
        val roots = if (compare(version, "0.1.0") > 0) listOf("siren", "siren-core") else listOf("siren")
        return roots.flatMap { root ->
            listOf(root to "jar", "$root-jvm" to "jar", "$root-android" to "aar",
                "$root-iosarm64" to "klib", "$root-iossimulatorarm64" to "klib")
        }
    }

    fun publicationPaths(version: String, component: SirenComponent = SirenComponent.SDK): List<String> {
        require(stable.matches(version)) { "Only stable versions can be verified as a release" }
        return publications(version, component).flatMap { (module, extension) ->
            val prefix = "$groupPath/$module/$version/$module-$version"
            buildList {
                add("$prefix.pom"); add("$prefix.pom.asc"); add("$prefix.module"); add("$prefix.module.asc")
                add("$prefix.$extension"); add("$prefix.$extension.asc")
                listOf("sources", "javadoc").forEach { classifier ->
                    add("$prefix-$classifier.jar"); add("$prefix-$classifier.jar.asc")
                }
                if (extension == "klib") {
                    if (component == SirenComponent.MOBILE || (component == SirenComponent.SDK && version == "0.1.0")) {
                        add("$prefix-cinterop-sherpaNative.klib"); add("$prefix-cinterop-sherpaNative.klib.asc")
                    }
                    add("$prefix-metadata.jar"); add("$prefix-metadata.jar.asc")
                }
            }
        }
    }

    /** Use the same inventory for local preflight and public delivery. Check presence, not signature trust. */
    fun checkStagedFiles(repository: File, version: String, requireSignatures: Boolean,
        component: SirenComponent = SirenComponent.SDK): List<String> {
        val expected = publicationPaths(version, component).filter { requireSignatures || !it.endsWith(".asc") }
        expected.forEach { path ->
            val file = repository.resolve(path)
            check(file.isFile && file.length() > 0) { "Missing or empty staged file: $path" }
            if (path.endsWith(".asc")) {
                check(file.useLines { it.firstOrNull() } == "-----BEGIN PGP SIGNATURE-----") {
                    "Expected an armored signature for $path"
                }
            }
        }
        return expected
    }

    fun publicationStatus(version: String, component: SirenComponent = SirenComponent.SDK,
        status: (String, Map<String, String>) -> Int = ::httpStatus): Map<String, Int> {
        val executor = Executors.newFixedThreadPool(6)
        return try {
            executor.invokeAll(publicationPaths(version, component).map { path -> Callable { path to status("$central/$path", emptyMap()) } })
                .map { it.get() }.toMap()
        } finally { executor.shutdown() }
    }

    private fun httpStatus(url: String, headers: Map<String, String>): Int {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        connection.requestMethod = "HEAD"
        connection.connectTimeout = 15_000
        connection.readTimeout = 30_000
        connection.useCaches = false
        connection.setRequestProperty("User-Agent", "Siren-release-guard")
        headers.forEach(connection::setRequestProperty)
        return try { connection.responseCode } finally { connection.disconnect() }
    }
}

@DisableCachingByDefault(because = "Release availability is remote mutable state and must be checked every time")
abstract class ValidateSirenRelease : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val propertiesFile: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val changelogFile: RegularFileProperty
    @get:Input abstract val component: Property<SirenComponent>
    @get:Input abstract val runtimeVersion: Property<String>
    @get:Input abstract val confirmVersion: Property<String>
    @get:Input abstract val publicationVersion: Property<String>
    @get:Input abstract val branchRef: Property<String>
    @get:Input abstract val repository: Property<String>
    @get:Input abstract val expectedCommit: Property<String>
    @get:Internal abstract val githubToken: Property<String>
    @get:Internal abstract val githubOutputPath: Property<String>
    @get:OutputFile abstract val notesFile: RegularFileProperty
    @get:OutputFile abstract val metadataFile: RegularFileProperty
    init { outputs.upToDateWhen { false } }

    @TaskAction fun validate() {
        val root = propertiesFile.get().asFile.parentFile
        val ref = branchRef.get().ifBlank { git(root, "symbolic-ref", "--quiet", "HEAD") }
        val selected = component.get()
        val source = propertiesFile.get().asFile.readText()
        // Also reject an override of the runtime pin during an SDK-only release.
        SirenReleaseChecks.configuredVersion(source, runtimeVersion.get(), "sirenRuntimeVersion")
        val configured = SirenReleaseChecks.configuredVersion(source, publicationVersion.get(), selected.versionKey)
        val release = SirenReleaseChecks.validateVersion(configured, confirmVersion.get(), ref,
            git(root, "tag", "--list", "${selected.tagPrefix}*").lines(), selected)
        SirenReleaseChecks.requireCleanWorkspace(git(root, "status", "--porcelain"))
        val commit = git(root, "rev-parse", "HEAD")
        check(expectedCommit.get().isBlank() || commit == expectedCommit.get()) { "Checkout commit does not match the dispatched GitHub SHA" }
        val section = SirenReleaseChecks.changelogSection(changelogFile.get().asFile.readText(), release.version)
        SirenReleaseChecks.requireUnpublished(repository.get(), release, githubToken.get())
        notesFile.get().asFile.apply { parentFile.mkdirs() }.writeText(
            "${selected.title} ${release.version}\n\nBuilt from main (`$commit`).\n\n$section\n")
        val metadata = mapOf(
            "component" to selected.id, "title" to selected.title, "version" to release.version,
            "sdk_version" to SirenReleaseChecks.configuredVersion(source), "tag" to release.tag,
            "previous_tag" to release.previousTag, "commit" to commit,
        )
        metadataFile.get().asFile.apply { parentFile.mkdirs() }.writeText(GsonBuilder().setPrettyPrinting().create().toJson(metadata) + "\n")
        githubOutputPath.get().takeIf(String::isNotBlank)?.let { output ->
            File(output).appendText(metadata.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" })
        }
        logger.lifecycle("Validated unpublished Siren ${release.version}; release notes: ${notesFile.get().asFile}")
    }

    private fun git(root: File, vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args).directory(root).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText().trim()
        check(process.waitFor() == 0) { "Git release-context validation failed: $output" }
        return output
    }
}

@DisableCachingByDefault(because = "Checks the exact files in the current local publication repository")
abstract class VerifySirenStagedPublication : DefaultTask() {
    @get:Input abstract val runtimeVersion: Property<String>
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val stagingRepository: DirectoryProperty
    @get:Input abstract val component: Property<SirenComponent>
    @get:Input abstract val releaseVersion: Property<String>
    @get:Input abstract val priorBytes: Property<Long>
    @get:Input abstract val requireSignatures: Property<Boolean>
    @get:OutputFile abstract val reportFile: RegularFileProperty
    init { outputs.upToDateWhen { false } }

    @TaskAction fun verify() {
        val version = releaseVersion.get()
        val signed = requireSignatures.get()
        val repo = stagingRepository.get().asFile
        val selected = component.get()
        val files = SirenReleaseChecks.checkStagedFiles(repo, version, signed, selected)
        val size = SirenPublicationBudget.measure(repo, files)
        if (selected != SirenComponent.SDK || version != "0.1.0") {
            SirenRuntimeLayout.verify(repo, files, selected, runtimeVersion.get())
        }
        val report = mapOf("component" to selected.id, "version" to version, "signaturesRequired" to signed,
            "files" to files, "budget" to size, "priorBytes" to priorBytes.get())
        reportFile.get().asFile.apply { parentFile.mkdirs() }
            .writeText(GsonBuilder().setPrettyPrinting().create().toJson(report) + "\n")
        logger.lifecycle("Checked ${files.size} staged files for ${selected.title} $version (signatures required: $signed). " +
            "Budgeted ${size.budgetedBytes} bytes, prior monthly usage ${priorBytes.get()} bytes.")
        SirenPublicationBudget.requireWithinLimit(size.budgetedBytes, priorBytes.get())
    }
}

@DisableCachingByDefault(because = "Checks delivery and signatures on the public Maven Central repository")
abstract class VerifySirenCentralPublication : DefaultTask() {
    @get:Input abstract val component: Property<SirenComponent>
    @get:Input abstract val releaseVersion: Property<String>
    @get:Input abstract val attempts: Property<Int>
    @get:Input abstract val pauseSeconds: Property<Int>
    @get:OutputFile abstract val reportFile: RegularFileProperty
    init { outputs.upToDateWhen { false } }

    @TaskAction fun verify() {
        require(attempts.get() > 0 && pauseSeconds.get() >= 0)
        repeat(attempts.get()) { attempt ->
            val statuses = SirenReleaseChecks.publicationStatus(releaseVersion.get(), component.get())
            val bad = statuses.filterValues { it != 200 && it != 404 }
            val missing = statuses.filterValues { it != 200 }
            reportFile.get().asFile.apply { parentFile.mkdirs() }.writeText(GsonBuilder().setPrettyPrinting().create().toJson(
                mapOf("component" to component.get().id, "version" to releaseVersion.get(), "attempt" to attempt + 1, "verified" to missing.isEmpty(), "files" to statuses)) + "\n")
            check(bad.isEmpty()) { "Cannot verify Central delivery: ${bad.entries.first()}" }
            if (missing.isEmpty()) { logger.lifecycle("Verified ${statuses.size} public artifacts/metadata/signatures"); return }
            check(attempt < attempts.get() - 1) { "Central propagation incomplete: ${missing.size} expected files are missing" }
            logger.lifecycle("Waiting for Central propagation: ${missing.size} files missing (${attempt + 1}/${attempts.get()})")
            Thread.sleep(pauseSeconds.get() * 1000L)
        }
    }
}
