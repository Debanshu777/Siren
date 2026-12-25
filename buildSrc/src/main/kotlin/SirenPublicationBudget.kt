import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes

/** Counts the selected Maven publications, never every artifact left in the staging repository. */
object SirenPublicationBudget {
    const val LIMIT_BYTES = 80_000_000L

    private val inventoryPath = Regex(
        """io/github/debanshu777/(siren(?:-core|-runtime-mobile|-runtime-desktop)?)""" +
            """(?:-(?:android|jvm|iosarm64|iossimulatorarm64))?/\d+\.\d+\.\d+/[\w.-]+\.(?:aar|jar|klib|module|pom)(?:\.asc)?"""
    )
    private val checksumLengths = mapOf("md5" to 32L, "sha1" to 40L, "sha256" to 64L, "sha512" to 128L)

    open class Totals internal constructor(
        val actualBytes: Long,
        val fileCount: Int,
        val expectedFileCount: Int,
        val allowanceBytes: Long,
    ) {
        val budgetedBytes = Math.addExact(actualBytes, allowanceBytes)
        val underLimit = budgetedBytes < LIMIT_BYTES
    }

    class Report internal constructor(val families: Map<String, Totals>) : Totals(
        families.values.fold(0L) { sum, family -> Math.addExact(sum, family.actualBytes) },
        families.values.fold(0) { sum, family -> Math.addExact(sum, family.fileCount) },
        families.values.fold(0) { sum, family -> Math.addExact(sum, family.expectedFileCount) },
        families.values.fold(0L) { sum, family -> Math.addExact(sum, family.allowanceBytes) },
    )

    /** Pass the signed inventory when checking a release. An unsigned preview excludes signatures. */
    fun measure(repository: File, files: List<String>): Report {
        require(files.isNotEmpty() && files.distinct().size == files.size) { "Expected a nonempty, unique publication inventory" }
        val root = repository.toPath().toRealPath()
        val families = files.groupBy { path ->
            requireNotNull(inventoryPath.matchEntire(path)) { "Unexpected Siren publication path: $path" }.groupValues[1]
        }
        return Report(families.mapValues { (_, paths) ->
            var actual = 0L
            var allowance = 0L
            var count = 0
            for (path in paths) {
                val file = root.resolve(path)
                check(file.parent.toRealPath() == file.parent) { "Linked staging directory for $path" }
                actual = Math.addExact(actual, checkNotNull(size(file)) { "Missing staged file: $path" })
                count = Math.incrementExact(count)
                for ((suffix, length) in checksumLengths) {
                    val bytes = size(root.resolve("$path.$suffix"))
                    if (bytes == null) {
                        // Gradle may omit checksums for signatures. Allow a hex digest plus CRLF.
                        allowance = Math.addExact(allowance, length + 2)
                    } else {
                        actual = Math.addExact(actual, bytes)
                        count = Math.incrementExact(count)
                    }
                }
            }
            Totals(actual, count, Math.multiplyExact(paths.size, 1 + checksumLengths.size), allowance)
        })
    }

    private fun size(path: Path): Long? = try {
        val entry = Files.readAttributes(path, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        check(entry.isRegularFile && entry.size() > 0) { "Expected a nonempty, regular staged file: $path" }
        entry.size()
    } catch (_: NoSuchFileException) {
        null
    }

    /** Usage already includes every namespace in the organization for the current calendar month. */
    fun requireWithinLimit(budgetedBytes: Long, usedBytes: Long = 0L): Long {
        require(budgetedBytes >= 0 && usedBytes >= 0) { "Publication bytes and monthly usage must be nonnegative" }
        check(usedBytes < LIMIT_BYTES && budgetedBytes < LIMIT_BYTES - usedBytes) {
            "Monthly publishing budget exceeded: $usedBytes bytes used + $budgetedBytes planned must be below $LIMIT_BYTES bytes"
        }
        return usedBytes + budgetedBytes
    }
}
