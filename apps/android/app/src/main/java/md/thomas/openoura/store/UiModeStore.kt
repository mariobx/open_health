package md.thomas.openoura.store

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class AppUiMode(val id: String, val label: String, val subtitle: String) {
    CLASSIC("classic", "Classic", "Quiet Ink paper & modular preset list"),
    NIGHT_SPEC("night_spec", "Night Spec", "True monochrome dark shell, Insights deck, Vitals & Trends"),
    ;

    companion object {
        fun fromId(raw: String?): AppUiMode {
            val normalized = raw?.trim()?.lowercase() ?: return CLASSIC
            return entries.firstOrNull { it.id == normalized } ?: CLASSIC
        }
    }
}

/**
 * Local file persistence for the user's interface mode (`ui-mode.json` in `context.filesDir`).
 * Uses synchronized atomic temporary-file replacement and falls back cleanly to [AppUiMode.CLASSIC],
 * including when migrating legacy `"ring_dark"` payloads.
 */
object UiModeStore {

    internal const val FILE_NAME: String = "ui-mode.json"
    internal const val MAX_FILE_BYTES: Long = 16L * 1024L
    private val lock = Any()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private data class Payload(
        val mode: String = AppUiMode.CLASSIC.id,
    )

    fun load(context: Context): AppUiMode = loadFromDir(context.filesDir)

    fun save(context: Context, mode: AppUiMode) {
        saveToDir(context.filesDir, mode)
    }

    internal fun loadFromDir(dir: File): AppUiMode = synchronized(lock) {
        val file = File(dir, FILE_NAME)
        if (!file.isFile) return AppUiMode.CLASSIC
        val length = file.length()
        if (length <= 0L || length > MAX_FILE_BYTES) return AppUiMode.CLASSIC
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val payload = json.decodeFromString(Payload.serializer(), raw)
            AppUiMode.fromId(payload.mode)
        } catch (_: Throwable) {
            AppUiMode.CLASSIC
        }
    }

    internal fun saveToDir(dir: File, mode: AppUiMode) {
        synchronized(lock) {
            val dst = File(dir, FILE_NAME)
            val tmp = File(dir, "$FILE_NAME.tmp")
            try {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                val encoded = json.encodeToString(Payload.serializer(), Payload(mode = mode.id))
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
