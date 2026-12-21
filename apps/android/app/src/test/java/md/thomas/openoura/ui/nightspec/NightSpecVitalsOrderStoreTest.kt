package md.thomas.openoura.ui.nightspec

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class NightSpecVitalsOrderStoreTest {

    @Test
    fun `default order contains all 7 Vitals sections and moveUp moveDown clamp safely`() {
        val defaults = NightSpecVitalsSection.defaultOrder()
        assertEquals(7, defaults.size)
        assertEquals(NightSpecVitalsSection.READINESS, defaults.first())
        assertEquals(NightSpecVitalsSection.SYMPTOM_STRESS, defaults.last())

        // Out-of-bounds moves are safe no-ops
        assertEquals(defaults, NightSpecVitalsOrderStore.moveUp(defaults, 0))
        assertEquals(defaults, NightSpecVitalsOrderStore.moveDown(defaults, defaults.lastIndex))

        val movedSleepFirst = NightSpecVitalsOrderStore.moveUp(defaults, 1)
        assertEquals(NightSpecVitalsSection.SLEEP, movedSleepFirst[0])
        assertEquals(NightSpecVitalsSection.READINESS, movedSleepFirst[1])

        val restored = NightSpecVitalsOrderStore.moveDown(movedSleepFirst, 0)
        assertEquals(defaults, restored)
    }

    @Test
    fun `saveToDir and loadFromDir persist custom Vitals order atomically without temp leftovers`() {
        val tmpDir = Files.createTempDirectory("nightspec-vitals-order").toFile()
        try {
            assertEquals(NightSpecVitalsSection.defaultOrder(), NightSpecVitalsOrderStore.loadFromDir(tmpDir))

            val custom = listOf(
                NightSpecVitalsSection.SLEEP,
                NightSpecVitalsSection.BODY_TEMPERATURE,
                NightSpecVitalsSection.READINESS,
                NightSpecVitalsSection.DAYTIME_HR,
                NightSpecVitalsSection.ACTIVITY,
                NightSpecVitalsSection.OXYGEN_BREATHING,
                NightSpecVitalsSection.SYMPTOM_STRESS,
            )
            NightSpecVitalsOrderStore.saveToDir(tmpDir, custom)

            val savedFile = File(tmpDir, NightSpecVitalsOrderStore.FILE_NAME)
            val tempFile = File(tmpDir, "${NightSpecVitalsOrderStore.FILE_NAME}.tmp")
            assertTrue(savedFile.isFile)
            assertFalse(tempFile.exists())
            assertEquals(custom, NightSpecVitalsOrderStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `loadFromDir recovers missing sections, deduplicates, and ignores corrupt payloads`() {
        val tmpDir = Files.createTempDirectory("nightspec-vitals-corrupt").toFile()
        try {
            val file = File(tmpDir, NightSpecVitalsOrderStore.FILE_NAME)

            // Partial + duplicate + unknown IDs -> preserves valid prefix and appends remaining sections
            file.writeText("""{"sectionIds":["body_temperature","unknown_future","body_temperature","sleep"]}""", Charsets.UTF_8)
            val loaded = NightSpecVitalsOrderStore.loadFromDir(tmpDir)
            assertEquals(7, loaded.size)
            assertEquals(NightSpecVitalsSection.BODY_TEMPERATURE, loaded[0])
            assertEquals(NightSpecVitalsSection.SLEEP, loaded[1])
            assertEquals(NightSpecVitalsSection.READINESS, loaded[2])

            // Corrupt JSON falls back cleanly to defaultOrder()
            file.writeText("{corrupt", Charsets.UTF_8)
            assertEquals(NightSpecVitalsSection.defaultOrder(), NightSpecVitalsOrderStore.loadFromDir(tmpDir))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
