package md.thomas.openoura.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class UiModeStoreTest {

    @Test
    fun `loadFromDir defaults to CLASSIC when file or directory is absent`() {
        val tmpDir = Files.createTempDirectory("ui-mode-missing").toFile()
        try {
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tmpDir))
            val nonExistentChild = File(tmpDir, "does-not-exist")
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(nonExistentChild))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `saveToDir and loadFromDir round-trip NIGHT_SPEC and CLASSIC cleanly`() {
        val tmpDir = Files.createTempDirectory("ui-mode-roundtrip").toFile()
        try {
            UiModeStore.saveToDir(tmpDir, AppUiMode.NIGHT_SPEC)
            val savedFile = File(tmpDir, UiModeStore.FILE_NAME)
            val tempFile = File(tmpDir, "${UiModeStore.FILE_NAME}.tmp")
            assertTrue(savedFile.isFile)
            assertFalse(tempFile.exists())
            assertEquals(AppUiMode.NIGHT_SPEC, UiModeStore.loadFromDir(tmpDir))

            UiModeStore.saveToDir(tmpDir, AppUiMode.CLASSIC)
            assertTrue(savedFile.isFile)
            assertFalse(tempFile.exists())
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `legacy ring_dark id migrates cleanly to CLASSIC while night_spec resolves to NIGHT_SPEC`() {
        assertEquals(AppUiMode.CLASSIC, AppUiMode.fromId("ring_dark"))
        assertEquals(AppUiMode.CLASSIC, AppUiMode.fromId("  RING_DARK  "))
        assertEquals(AppUiMode.NIGHT_SPEC, AppUiMode.fromId("night_spec"))
        assertEquals(AppUiMode.NIGHT_SPEC, AppUiMode.fromId("  NIGHT_SPEC  "))

        val tmpDir = Files.createTempDirectory("ui-mode-legacy-migration").toFile()
        try {
            val file = File(tmpDir, UiModeStore.FILE_NAME)
            file.writeText("""{"mode":"ring_dark"}""", Charsets.UTF_8)
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tmpDir))

            file.writeText("""{"mode":"night_spec"}""", Charsets.UTF_8)
            assertEquals(AppUiMode.NIGHT_SPEC, UiModeStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `repeated overwrites remain atomic and leave no leftover temp files`() {
        val tmpDir = Files.createTempDirectory("ui-mode-overwrite").toFile()
        try {
            val sequence = listOf(
                AppUiMode.NIGHT_SPEC,
                AppUiMode.CLASSIC,
                AppUiMode.NIGHT_SPEC,
                AppUiMode.NIGHT_SPEC,
                AppUiMode.CLASSIC,
                AppUiMode.NIGHT_SPEC,
            )
            val savedFile = File(tmpDir, UiModeStore.FILE_NAME)
            val tempFile = File(tmpDir, "${UiModeStore.FILE_NAME}.tmp")
            for (expected in sequence) {
                UiModeStore.saveToDir(tmpDir, expected)
                assertTrue(savedFile.isFile)
                assertFalse(tempFile.exists())
                assertEquals(expected, UiModeStore.loadFromDir(tmpDir))
            }
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `loadFromDir creates missing directory on save and ignores unknown json fields`() {
        val tmpDir = Files.createTempDirectory("ui-mode-extra-fields").toFile()
        try {
            val nested = File(tmpDir, "nested/config")
            UiModeStore.saveToDir(nested, AppUiMode.NIGHT_SPEC)
            assertEquals(AppUiMode.NIGHT_SPEC, UiModeStore.loadFromDir(nested))

            val file = File(tmpDir, UiModeStore.FILE_NAME)
            file.writeText("""{"mode":"night_spec","schemaVersion":3,"extra":true}""", Charsets.UTF_8)
            assertEquals(AppUiMode.NIGHT_SPEC, UiModeStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `loadFromDir falls back to CLASSIC on corrupt, unknown, empty, or oversized payloads`() {
        val tmpDir = Files.createTempDirectory("ui-mode-corrupt").toFile()
        try {
            val file = File(tmpDir, UiModeStore.FILE_NAME)

            val invalidPayloads = listOf(
                "",
                "   \n\t  ",
                "{not valid json",
                "[]",
                """{"mode": 42}""",
                """{"mode": ""}""",
                """{"mode": "neon_purple"}""",
                """{"mode": "ring_dark"}""",
                """{"wrongField": "night_spec"}""",
            )
            for (payload in invalidPayloads) {
                file.writeText(payload, Charsets.UTF_8)
                assertEquals(
                    "Expected CLASSIC fallback for payload: $payload",
                    AppUiMode.CLASSIC,
                    UiModeStore.loadFromDir(tmpDir),
                )
            }

            val oversized = """{"mode":"night_spec","pad":"${"x".repeat(UiModeStore.MAX_FILE_BYTES.toInt() + 128)}"}"""
            file.writeText(oversized, Charsets.UTF_8)
            assertTrue(file.length() > UiModeStore.MAX_FILE_BYTES)
            assertEquals(AppUiMode.CLASSIC, UiModeStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
