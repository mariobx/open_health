package md.thomas.openoura.ui.nightspec

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class NightSpecVitalsSection(
    val id: String,
    val title: String,
    val subtitle: String,
) {
    READINESS("readiness", "Readiness", "Recovery, Sleep, and Body balance contributors"),
    SLEEP("sleep", "Sleep", "Hypnogram, stage durations, and nightly movement"),
    ACTIVITY("activity", "Activity", "96-bucket intensity profile and daily burn"),
    DAYTIME_HR("daytime_hr", "Daytime Heart Rate", "24-hour range sticks and Restorative Time"),
    OXYGEN_BREATHING("oxygen_breathing", "Blood Oxygen & Breathing", "SpO2 curve and nocturnal respiratory rate"),
    BODY_TEMPERATURE("body_temperature", "Body Temperature", "Nightly baseline shift across the 7-stop ramp"),
    SYMPTOM_STRESS("symptom_stress", "Symptom Radar & Stress", "Biomarker radar, daytime stress, and resilience"),
    ;

    companion object {
        fun defaultOrder(): List<NightSpecVitalsSection> = entries.toList()

        fun fromId(raw: String?): NightSpecVitalsSection? {
            val clean = raw?.trim()?.lowercase() ?: return null
            return entries.firstOrNull { it.id == clean }
        }
    }
}

/**
 * Atomic file store (`filesDir/nightspec-vitals-order.json`) and pure-JVM reorder operations
 * backing the "Customize Vitals" section reorder workflow in Night Spec.
 */
object NightSpecVitalsOrderStore {

    internal const val FILE_NAME: String = "nightspec-vitals-order.json"
    internal const val MAX_FILE_BYTES: Long = 16L * 1024L
    private val lock = Any()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class Payload(
        val sectionIds: List<String> = emptyList(),
    )

    fun sanitizeIds(rawIds: List<String>): List<NightSpecVitalsSection> {
        val seen = LinkedHashSet<NightSpecVitalsSection>()
        for (id in rawIds) {
            val matched = NightSpecVitalsSection.fromId(id)
            if (matched != null) seen.add(matched)
        }
        for (fallback in NightSpecVitalsSection.entries) {
            seen.add(fallback)
        }
        return seen.toList()
    }

    fun sanitizeOrder(order: List<NightSpecVitalsSection>): List<NightSpecVitalsSection> =
        sanitizeIds(order.map { it.id })

    fun moveUp(order: List<NightSpecVitalsSection>, index: Int): List<NightSpecVitalsSection> {
        val clean = sanitizeOrder(order).toMutableList()
        if (index !in 1..clean.lastIndex) return clean
        val tmp = clean[index - 1]
        clean[index - 1] = clean[index]
        clean[index] = tmp
        return clean
    }

    fun moveDown(order: List<NightSpecVitalsSection>, index: Int): List<NightSpecVitalsSection> {
        val clean = sanitizeOrder(order).toMutableList()
        if (index !in 0 until clean.lastIndex) return clean
        val tmp = clean[index + 1]
        clean[index + 1] = clean[index]
        clean[index] = tmp
        return clean
    }

    fun load(context: Context): List<NightSpecVitalsSection> = loadFromDir(context.filesDir)

    fun save(context: Context, order: List<NightSpecVitalsSection>) {
        saveToDir(context.filesDir, order)
    }

    fun reset(context: Context): List<NightSpecVitalsSection> {
        val defaults = NightSpecVitalsSection.defaultOrder()
        saveToDir(context.filesDir, defaults)
        return defaults
    }

    internal fun loadFromDir(dir: File): List<NightSpecVitalsSection> = synchronized(lock) {
        val file = File(dir, FILE_NAME)
        if (!file.isFile) return NightSpecVitalsSection.defaultOrder()
        val length = file.length()
        if (length <= 0L || length > MAX_FILE_BYTES) return NightSpecVitalsSection.defaultOrder()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val payload = json.decodeFromString(Payload.serializer(), raw)
            sanitizeIds(payload.sectionIds)
        } catch (_: Throwable) {
            NightSpecVitalsSection.defaultOrder()
        }
    }

    internal fun saveToDir(dir: File, order: List<NightSpecVitalsSection>) {
        val clean = sanitizeOrder(order)
        synchronized(lock) {
            val dst = File(dir, FILE_NAME)
            val tmp = File(dir, "$FILE_NAME.tmp")
            try {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                val encoded = json.encodeToString(
                    Payload.serializer(),
                    Payload(sectionIds = clean.map { it.id }),
                )
                tmp.writeText(encoded, Charsets.UTF_8)
                atomicReplace(tmp, dst)
            } catch (_: Throwable) {
                runCatching {
                    if (tmp.exists()) tmp.delete()
                }
            }
        }
    }

    private fun atomicReplace(src: File, dst: File) {
        try {
            Files.move(
                src.toPath(),
                dst.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(src.toPath(), dst.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
