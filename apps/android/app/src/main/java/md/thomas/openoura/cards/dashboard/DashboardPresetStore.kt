package md.thomas.openoura.cards.dashboard

import android.content.Context
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Local file persistence for the user's Dashboard presets (`dashboard-presets.json` in
 * `context.filesDir`). Uses atomic temporary-file replacement and never logs personal data.
 */
object DashboardPresetStore {

    internal const val FILE_NAME: String = "dashboard-presets.json"
    private const val MAX_FILE_BYTES: Long = 1024L * 1024L
    private val lock = Any()

    /** Loads and sanitizes the persisted Dashboard configuration, falling back to defaults. */
    fun load(context: Context): DashboardConfig = loadFromDir(context.filesDir)

    /** Persists a sanitized [config] atomically into private app storage. */
    fun save(context: Context, config: DashboardConfig) {
        saveToDir(context.filesDir, config)
    }

    /** Resets all built-in and custom presets back to factory defaults and persists the reset. */
    fun resetAll(context: Context): DashboardConfig = resetInDir(context.filesDir)

    internal fun loadFromDir(dir: File): DashboardConfig = synchronized(lock) {
        val file = File(dir, FILE_NAME)
        if (!file.isFile) return DashboardPresetsEngine.defaultConfig()
        val length = file.length()
        if (length <= 0L || length > MAX_FILE_BYTES) return DashboardPresetsEngine.defaultConfig()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            DashboardPresetsEngine.decodeConfig(raw)
        } catch (_: Throwable) {
            DashboardPresetsEngine.defaultConfig()
        }
    }

    internal fun saveToDir(dir: File, config: DashboardConfig) {
        synchronized(lock) {
            val clean = DashboardPresetsEngine.sanitize(config)
            val dst = File(dir, FILE_NAME)
            val tmp = File(dir, "$FILE_NAME.tmp")
            try {
                if (!dir.exists()) {
                    dir.mkdirs()
                }
                val encoded = DashboardPresetsEngine.encodeConfig(clean)
                tmp.writeText(encoded, Charsets.UTF_8)
                atomicReplace(tmp, dst)
            } catch (_: Throwable) {
                runCatching {
                    if (tmp.exists()) tmp.delete()
                }
            }
        }
    }

    internal fun resetInDir(dir: File): DashboardConfig = synchronized(lock) {
        val defaults = DashboardPresetsEngine.defaultConfig()
        val dst = File(dir, FILE_NAME)
        val tmp = File(dir, "$FILE_NAME.tmp")
        runCatching {
            if (tmp.exists()) tmp.delete()
        }
        try {
            if (!dir.exists()) {
                dir.mkdirs()
            }
            val encoded = DashboardPresetsEngine.encodeConfig(defaults)
            tmp.writeText(encoded, Charsets.UTF_8)
            atomicReplace(tmp, dst)
        } catch (_: Throwable) {
            runCatching {
                if (tmp.exists()) tmp.delete()
                if (dst.exists()) dst.delete()
            }
        }
        defaults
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
