import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.work.DisableCachingByDefault
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile

@DisableCachingByDefault(because = "Verify the packed simulator archives for each publication")
abstract class VerifySirenSimulatorKlib : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NONE)
    abstract val klib: ConfigurableFileCollection

    @TaskAction fun verify() {
        SirenSimulatorArchives.verifyKlib(klib.singleFile)
    }
}

/** Only the two reviewed universal archives shipped in the pinned simulator XCFrameworks. */
internal object SirenSimulatorArchives {
    // Independent pins for the original FAT file and the exact arm64 archive within it.
    // To review an upstream update, compare each slice with xcrun lipo -thin arm64.
    internal data class Pin(val universal: String, val arm64: String)
    private val pins = mapOf(
        "SherpaOnnxC" to Pin(
            "115d42ab19b8a05b5e56ab169659840973bb05aedcb16f8b1a5043cabd21931a",
            "952930f923418e8f4e922b5bc4121e12d75b53cb21a3c9b4eddcca12311e375c",
        ),
        "onnxruntime" to Pin(
            "dae3796de12a18657107505720b49bac031b49cd19f33f7f8b5a4158484f3b3d",
            "276c6169d682280be41cf5655e489e82ba2626328cc8bc76c8f4ca4397233041",
        ),
    )

    fun extract(sources: List<File>, directory: File) {
        require(sources.size == pins.size && sources.map { it.name }.toSet() == pins.keys) {
            "Only the pinned Sherpa and ONNX simulator archives can be sliced"
        }
        sources.forEach { source ->
            extract(source, directory.resolve("lib${source.name}.a"), pins.getValue(source.name))
        }
    }

    fun verifyKlib(klib: File, expected: Map<String, String> = pins.mapValues { it.value.arm64 }) {
        val byPath = expected.mapKeys { (name, _) -> "default/targets/ios_simulator_arm64/included/lib$name.a" }
        ZipFile(klib).use { zip ->
            val archives = zip.entries().asSequence().filter { it.name.endsWith(".a") }.toList()
            require(archives.size == byPath.size && archives.map { it.name }.toSet() == byPath.keys) {
                "Unexpected static archives in simulator cinterop KLIB"
            }
            archives.forEach { archive ->
                val digest = MessageDigest.getInstance("SHA-256")
                DigestInputStream(zip.getInputStream(archive), digest).use { it.transferTo(OutputStream.nullOutputStream()) }
                require(digest.digest().joinToString("") { "%02x".format(it) } == byPath[archive.name]) {
                    "Incorrect arm64 archive in simulator cinterop KLIB: ${archive.name}"
                }
            }
        }
    }

    internal fun extract(source: File, destination: File, pin: Pin) {
        require(source.isFile && !Files.isSymbolicLink(source.toPath()) && SpeechArtifacts.sha256(source) == pin.universal) {
            "Unexpected universal simulator archive: ${source.name}"
        }
        // The pinned inputs use the big-endian, two-entry FAT32 layout. The arm64
        // entry is last. Copy its exact bytes without linking, re-archiving or stripping.
        RandomAccessFile(source, "r").use { input ->
            require(input.length() >= 48 && input.readInt() == 0xcafebabe.toInt() && input.readInt() == 2) {
                "Expected a two-architecture FAT32 simulator archive"
            }
            fun entry(cpu: Int, subtype: Int): Pair<Long, Long> {
                require(input.readInt() == cpu && input.readInt() == subtype) { "Wrong simulator architecture" }
                val offset = input.readInt().toLong()
                val size = input.readInt().toLong()
                require(input.readInt() == 3 && offset >= 48 && offset % 8 == 0L &&
                    size >= 8 && offset + size <= input.length()) { "Invalid simulator archive range" }
                return offset to size
            }
            val (intel, intelSize) = entry(0x01000007, 3) // CPU_TYPE_X86_64, CPU_SUBTYPE_X86_64_ALL
            val (arm, armSize) = entry(0x0100000c, 0) // CPU_TYPE_ARM64, CPU_SUBTYPE_ARM64_ALL
            require(intel == 48L && intel + intelSize == arm && arm + armSize == input.length()) {
                "Unexpected simulator slice boundaries"
            }
            input.seek(arm)
            require(input.readLong() == 0x213c617263683e0aL) { "The arm64 slice is not a static archive" } // !<arch>\n
            input.seek(arm)
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    val count = input.read(buffer)
                    if (count == -1) break
                    output.write(buffer, 0, count)
                }
            }
        }
        require(SpeechArtifacts.sha256(destination) == pin.arm64) {
            "The extracted arm64 archive differs from the reviewed bytes for ${source.name}"
        }
    }
}
