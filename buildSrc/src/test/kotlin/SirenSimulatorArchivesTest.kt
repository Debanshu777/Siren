import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith

class SirenSimulatorArchivesTest {
    private val arm64 = "!<arch>\narm-data".toByteArray()
    private val intel = "!<arch>\nx86-data".toByteArray()
    private fun universal(): ByteBuffer = ByteBuffer.allocate(48 + intel.size + arm64.size).apply {
        putInt(0xcafebabe.toInt()).putInt(2)
        putInt(0x01000007).putInt(3).putInt(48).putInt(intel.size).putInt(3)
        putInt(0x0100000c).putInt(0).putInt(48 + intel.size).putInt(arm64.size).putInt(3)
        put(intel).put(arm64)
    }

    @Test fun copiesOnlyTheArm64ArchiveAndPreservesTheInput() = withFixture { input, output, pin ->
        SirenSimulatorArchives.extract(input, output, pin)
        assertContentEquals(arm64, output.readBytes())
        assertContentEquals(universal().array(), input.readBytes())
    }

    @Test fun rejectsUnreviewedInputAndOutputEvenWhenLayoutMatches() = withFixture { input, output, pin ->
        assertFailsWith<IllegalArgumentException> { SirenSimulatorArchives.extract(input, output, pin.copy(arm64 = pin.universal)) }
        input.writeBytes(universal().put(56, 42).array()) // Only an unused Intel byte changed.
        assertFailsWith<IllegalArgumentException> { SirenSimulatorArchives.extract(input, output, pin) }
        assertFailsWith<IllegalArgumentException> { SirenSimulatorArchives.extract(listOf(input), output.parentFile) }
    }

    @Test fun rejectsMissingWrongOrOverlappingArchitectureAndMalformedArchive() = withFixture { input, output, pin ->
        for ((offset, value) in listOf(
            0 to 0, 4 to 1, 28 to 0x01000007, 32 to 2, 36 to 48,
            36 to Int.MAX_VALUE, 40 to -1, 40 to Int.MAX_VALUE, 44 to 9, 64 to 0,
        )) {
            input.writeBytes(universal().putInt(offset, value).array())
            val malformed = pin.copy(universal = SpeechArtifacts.sha256(input))
            assertFailsWith<IllegalArgumentException>("Bad field at $offset") {
                SirenSimulatorArchives.extract(input, output, malformed)
            }
        }
    }

    @Test fun verifiesThePackedKlibAndRejectsMissingExtraOrWrongSlices() = withFixture { _, output, pin ->
        fun pack(vararg entries: Pair<String, ByteArray>) {
            ZipOutputStream(output.outputStream()).use { zip ->
                for ((name, bytes) in entries) {
                    zip.putNextEntry(ZipEntry("default/targets/ios_simulator_arm64/included/lib$name.a"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
        }
        val expected = mapOf("fixture" to pin.arm64)
        pack("fixture" to arm64)
        SirenSimulatorArchives.verifyKlib(output, expected)
        pack()
        assertFailsWith<IllegalArgumentException> { SirenSimulatorArchives.verifyKlib(output, expected) }
        pack("fixture" to arm64, "extra" to intel)
        assertFailsWith<IllegalArgumentException> { SirenSimulatorArchives.verifyKlib(output, expected) }
        pack("fixture" to intel)
        assertFailsWith<IllegalArgumentException> { SirenSimulatorArchives.verifyKlib(output, expected) }
    }

    private fun withFixture(test: (File, File, SirenSimulatorArchives.Pin) -> Unit) {
        val directory = Files.createTempDirectory("siren-simulator-archives").toFile()
        try {
            val source = directory.resolve("universal").apply { writeBytes(universal().array()) }
            val expected = directory.resolve("expected.a").apply { writeBytes(arm64) }
            test(source, directory.resolve("output.a"),
                SirenSimulatorArchives.Pin(SpeechArtifacts.sha256(source), SpeechArtifacts.sha256(expected)))
        } finally {
            directory.deleteRecursively()
        }
    }
}
