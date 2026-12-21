package md.thomas.openoura.homelab

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import md.thomas.openoura.ble.SyncEngine
import md.thomas.openoura.core.Core
import md.thomas.openoura.data.Profile
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.diag.Diagnostics
import md.thomas.openoura.store.Crypto
import md.thomas.openoura.store.DB
import md.thomas.openoura.store.Prefs
import md.thomas.openoura.store.ProfileStore
import md.thomas.openoura.store.RingKeyStore
import md.thomas.openoura.store.SummaryCache
import md.thomas.openoura.store.isValidRingKey
import md.thomas.openoura.store.secretFingerprint
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Outcome of a Manzi homelab database push or pull.
 */
@Serializable
data class HubTransferSummary(
    val ok: Boolean = false,
    val bytes: Long = 0L,
    val events: Long? = null,
    val error: String? = null,
)

/**
 * One cited research paper entry returned by `GET /api/papers` on the Manzi hub.
 */
@Serializable
data class HubPaperEntry(
    val key: String,
    val status: String,
    val filename: String? = null,
    val path: String? = null,
    val pdfUrl: String? = null,
    val title: String? = null,
) {
    val isOpenPdf: Boolean
        get() = status.equals("open_pdf", ignoreCase = true) && !filename.isNullOrBlank()

    val isPubmedAbstractOnly: Boolean
        get() = status.equals("pubmed_abstract_only", ignoreCase = true)
}

@Serializable
private data class RingKeyWire(
    val ok: Boolean? = null,
    val key: String? = null,
    val error: String? = null,
    val message: String? = null,
)

@Serializable
private data class HubImportWire(
    val ok: Boolean = false,
    val bytes: Long = 0L,
    val events: Long? = null,
    val error: String? = null,
    val message: String? = null,
)

/**
 * Tailscale homelab sync client for the Manzi OpenHealth hub (`https://oura.pakbania.nyc`).
 *
 * Uses only the Android JDK (`HttpURLConnection`, `SQLiteDatabase`) and `kotlinx.serialization`
 * so zero extra Gradle dependencies are required. All mutating and secret-bearing endpoints
 * send the `X-Oura-Dash: 1` CSRF guard header and attach Keystore-encrypted HTTP Basic Auth
 * credentials when configured. Raw 32-hex ring auth keys and hub credentials are never logged
 * or returned in status strings — only a 4-byte SHA-256 fingerprint via [secretFingerprint].
 */
object ManziSync {
    const val DEFAULT_HUB_URL = "https://oura.pakbania.nyc"

    const val PREF_HUB_URL = "homelab.manzi.url"
    const val PREF_AUTO_PUSH = "homelab.manzi.auto-push"
    const val PREF_LAST_STATUS = "homelab.manzi.last-status"
    const val PREF_LAST_SYNC_AT = "homelab.manzi.last-sync-at"
    const val PREF_HUB_USER_ENC = "homelab.hub.user.enc"
    const val PREF_HUB_PASS_ENC = "homelab.hub.pass.enc"

    private const val TAG = "homelab"
    private const val SECURE_PREFS = "ring-secure"
    private const val DASH_HEADER_NAME = "X-Oura-Dash"
    private const val DASH_HEADER_VALUE = "1"
    private const val AUTH_REJECTED_ERROR =
        "hub rejected login (401): check hub username and password"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 30_000
    private const val SQLITE_HEADER_MIN_BYTES = 100
    private const val PDF_HEADER_MIN_BYTES = 32
    private const val MAX_PDF_BYTES = 48L * 1024L * 1024L
    private const val PAPERS_CACHE_TTL_MS = 15L * 60L * 1000L
    private const val PAPERS_INDEX_CACHE_FILE = "papers-index-cache.json"
    private const val IO_BUFFER_BYTES = 8 * 1024
    private const val MAX_JSON_RESPONSE_BYTES = 512 * 1024
    private const val MAX_DELTA_RESPONSE_BYTES = 8 * 1024 * 1024
    private const val MAX_FULL_DB_DOWNLOAD_BYTES = 128L * 1024L * 1024L
    private const val DELTA_BATCH_LIMIT = 1000u
    private const val MAX_DELTA_BATCHES = 500

    private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
    private val PDF_MAGIC = "%PDF-".toByteArray(Charsets.US_ASCII)
    private val dbTransferInFlight = AtomicBoolean(false)
    private val papersLock = Any()
    @Volatile
    private var cachedPapersByNormKey: Map<String, HubPaperEntry>? = null
    @Volatile
    private var cachedPapersAtMs: Long = 0L
    @Volatile
    private var cachedPapersHubUrl: String? = null

    // ── Preferences ───────────────────────────────────────────────────────────

    fun serverUrl(context: Context): String {
        val stored = Prefs.of(context).getString(PREF_HUB_URL, null)
        return stored?.let(::normalizeAndValidateHubUrl) ?: DEFAULT_HUB_URL
    }

    /**
     * Validate, normalize, and persist the hub base URL. Returns the normalized URL on
     * success, or null without modifying stored preferences if [raw] is invalid.
     */
    fun setServerUrl(context: Context, raw: String): String? {
        val normalized = normalizeAndValidateHubUrl(raw) ?: return null
        Prefs.of(context).edit().putString(PREF_HUB_URL, normalized).apply()
        return normalized
    }

    /** Enabled by default so completed BLE syncs automatically mirror to Manzi over Tailscale. */
    fun autoPushEnabled(context: Context): Boolean =
        Prefs.of(context).getBoolean(PREF_AUTO_PUSH, true)

    fun setAutoPushEnabled(context: Context, enabled: Boolean) {
        Prefs.of(context).edit().putBoolean(PREF_AUTO_PUSH, enabled).apply()
    }

    fun lastStatus(context: Context): String =
        Prefs.of(context).getString(PREF_LAST_STATUS, "") ?: ""

    fun lastSyncAtMs(context: Context): Long? =
        Prefs.of(context).getLong(PREF_LAST_SYNC_AT, 0L).takeIf { it > 0L }

    private fun recordStatus(context: Context, status: String, succeeded: Boolean) {
        val editor = Prefs.of(context).edit().putString(PREF_LAST_STATUS, status)
        if (succeeded) {
            editor.putLong(PREF_LAST_SYNC_AT, System.currentTimeMillis())
        }
        editor.apply()
    }

    // ── Keystore-encrypted Hub Basic Auth ─────────────────────────────────────

    private fun securePrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(SECURE_PREFS, Context.MODE_PRIVATE)

    private fun loadEncrypted(context: Context, key: String): String {
        val sealed = securePrefs(context).getString(key, null) ?: return ""
        return try {
            String(Crypto.decrypt(sealed), Charsets.UTF_8)
        } catch (_: Exception) {
            // Keystore key gone (app data reset or restore onto new hardware).
            // Treat as unconfigured rather than crashing.
            ""
        }
    }

    fun hubUsername(context: Context): String = loadEncrypted(context, PREF_HUB_USER_ENC)

    fun hubPassword(context: Context): String = loadEncrypted(context, PREF_HUB_PASS_ENC)

    /**
     * Save hub Basic Auth credentials encrypted via Android Keystore [Crypto].
     * Trims surrounding whitespace on [username] while preserving [password] verbatim.
     * Clears stored credentials if both are blank.
     */
    fun saveHubCredentials(context: Context, username: String, password: String) {
        val trimmedUser = username.trim()
        if (trimmedUser.isEmpty() && password.isBlank()) {
            clearHubCredentials(context)
            return
        }
        val editor = securePrefs(context).edit()
        if (trimmedUser.isEmpty()) {
            editor.remove(PREF_HUB_USER_ENC)
        } else {
            editor.putString(PREF_HUB_USER_ENC, Crypto.encrypt(trimmedUser.toByteArray(Charsets.UTF_8)))
        }
        if (password.isEmpty()) {
            editor.remove(PREF_HUB_PASS_ENC)
        } else {
            editor.putString(PREF_HUB_PASS_ENC, Crypto.encrypt(password.toByteArray(Charsets.UTF_8)))
        }
        editor.apply()
    }

    fun clearHubCredentials(context: Context) {
        securePrefs(context).edit()
            .remove(PREF_HUB_USER_ENC)
            .remove(PREF_HUB_PASS_ENC)
            .apply()
    }

    fun hasHubCredentials(context: Context): Boolean = authHeader(context) != null

    /** Never log the returned Authorization header value. */
    fun authHeader(context: Context): String? =
        buildBasicAuthHeader(hubUsername(context), hubPassword(context))

    // ── Pure JVM-testable helpers ─────────────────────────────────────────────

    /**
     * Build an RFC 7617 HTTP Basic Authorization header (`"Basic <base64>"`), trimming
     * surrounding whitespace on [username] without trimming [password]. Returns `null`
     * if [username] is blank or [password] is empty. Never log the returned value.
     */
    fun buildBasicAuthHeader(username: String, password: String): String? {
        val trimmedUser = username.trim()
        if (trimmedUser.isEmpty() || password.isEmpty()) return null
        val encoded = Base64.getEncoder()
            .encodeToString("$trimmedUser:$password".toByteArray(Charsets.UTF_8))
        return "Basic $encoded"
    }

    /**
     * Trim whitespace and trailing `/`, requiring `https://` OR cleartext `http://` strictly
     * to loopback (`127.0.0.1` or `localhost`). Rejects blank, malformed, userinfo/query/fragment
     * URLs, and all non-loopback `http://`.
     */
    fun normalizeAndValidateHubUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        if (scheme != "https" && scheme != "http") return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
        val host = uri.host?.lowercase(Locale.US)?.takeIf { it.isNotBlank() } ?: return null
        if (uri.port != -1 && uri.port !in 1..65535) return null
        if (scheme == "http" && !isAllowedCleartextHost(host)) return null

        val cleanPath = (uri.rawPath ?: "").trimEnd('/')
        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        return "$scheme://$host$portPart$cleanPath"
    }

    /** True iff [bytes] has at least 100 bytes and begins with the 16-byte SQLite 3 magic header. */
    fun isValidSqliteHeader(bytes: ByteArray): Boolean {
        if (bytes.size < SQLITE_HEADER_MIN_BYTES) return false
        for (i in SQLITE_MAGIC.indices) {
            if (bytes[i] != SQLITE_MAGIC[i]) return false
        }
        return true
    }

    /**
     * Parse `{"key":"..."}` (or `{"ok":true,"key":"..."}`) using [SummaryJson] and validate
     * with [isValidRingKey]. Callers MUST NEVER log the returned key.
     */
    fun parseRingKeyResponse(json: String): String? {
        val wire = try {
            SummaryJson.decodeFromString(RingKeyWire.serializer(), json)
        } catch (_: Exception) {
            return null
        }
        if (wire.ok == false) return null
        val candidate = wire.key?.trim() ?: return null
        return candidate.takeIf(::isValidRingKey)
    }

    /**
     * Parse `{"ok":true,"bytes":...,"events":...,"error":...}` from `POST /api/db/import`.
     */
    fun parseHubImportResponse(json: String): HubTransferSummary = try {
        val wire = SummaryJson.decodeFromString(HubImportWire.serializer(), json)
        HubTransferSummary(
            ok = wire.ok,
            bytes = wire.bytes,
            events = wire.events,
            error = wire.error ?: wire.message,
        )
    } catch (_: Exception) {
        HubTransferSummary(ok = false, bytes = 0L, events = null, error = "invalid hub JSON response")
    }

    /** True iff [bytes] has at least 32 bytes and begins with the 5-byte `%PDF-` magic header. */
    fun isValidPdfHeader(bytes: ByteArray): Boolean {
        if (bytes.size < PDF_HEADER_MIN_BYTES) return false
        for (i in PDF_MAGIC.indices) {
            if (bytes[i] != PDF_MAGIC[i]) return false
        }
        return true
    }

    /** Normalizes a citation key (`"Plews 2013"`) for case-insensitive lookup against `/api/papers`. */
    fun normalizePaperKey(raw: String): String =
        raw.trim().lowercase(Locale.US).replace(Regex("\\s+"), " ")

    /** Sanitizes an arbitrary paper key or filename into a safe single-segment `.pdf` cache filename. */
    fun sanitizePaperFilename(raw: String): String? {
        val cleaned = File(raw.trim()).name
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .trim('_', '.')
        if (cleaned.isEmpty()) return null
        val stem = if (cleaned.lowercase(Locale.US).endsWith(".pdf")) {
            cleaned.dropLast(4).trim('_', '.')
        } else {
            cleaned
        }
        if (stem.isEmpty()) return null
        return "${stem.take(116)}.pdf"
    }

    /**
     * Parses `GET /api/papers` payloads cleanly across array, `{"papers":[...]}`, and
     * `{"papers":{"Key":{...}}}` wire formats. Keys in the returned map are normalized via
     * [normalizePaperKey].
     */
    fun parsePapersIndex(json: String): Map<String, HubPaperEntry> {
        val trimmed = json.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val root = try {
            SummaryJson.parseToJsonElement(trimmed)
        } catch (_: Exception) {
            return emptyMap()
        }
        val out = LinkedHashMap<String, HubPaperEntry>()

        fun putEntry(fallbackKey: String?, obj: JsonObject) {
            val rawKey = obj.str("key")
                ?: obj.str("citation_key")
                ?: obj.str("citationKey")
                ?: obj.str("id")
                ?: fallbackKey
                ?: return
            val cleanKey = rawKey.trim().takeIf { it.isNotEmpty() } ?: return
            val rawFile = obj.str("filename")
                ?: obj.str("file")
                ?: obj.str("pdf_filename")
                ?: obj.str("pdfFilename")
            val safeFile = rawFile?.let(::sanitizePaperFilename)
            val rawStatus = obj.str("status")
                ?: obj.str("access")
                ?: obj.str("kind")
                ?: if (safeFile != null) "open_pdf" else "unknown"
            val entry = HubPaperEntry(
                key = cleanKey,
                status = rawStatus.trim(),
                filename = safeFile,
                path = obj.str("path")?.trim()?.takeIf { it.startsWith("/") },
                pdfUrl = (obj.str("pdf_url") ?: obj.str("pdfUrl") ?: obj.str("download_url") ?: obj.str("url"))
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() },
                title = obj.str("title")?.trim()?.takeIf { it.isNotEmpty() },
            )
            out[normalizePaperKey(cleanKey)] = entry
        }

        fun ingestElement(el: JsonElement) {
            when (el) {
                is JsonArray -> {
                    for (item in el) {
                        if (item is JsonObject) putEntry(null, item)
                    }
                }
                is JsonObject -> {
                    val nested = el["papers"] ?: el["items"] ?: el["entries"]
                    if (nested != null) {
                        ingestElement(nested)
                    } else if (el.containsKey("key") || el.containsKey("status") || el.containsKey("filename")) {
                        putEntry(null, el)
                    } else {
                        for ((k, v) in el) {
                            if (v is JsonObject) {
                                putEntry(k, v)
                            } else if (v is JsonPrimitive && v.isString) {
                                val fileCandidate = sanitizePaperFilename(v.content)
                                if (fileCandidate != null && v.content.lowercase(Locale.US).endsWith(".pdf")) {
                                    out[normalizePaperKey(k)] = HubPaperEntry(
                                        key = k,
                                        status = "open_pdf",
                                        filename = fileCandidate,
                                    )
                                }
                            }
                        }
                    }
                }
                else -> Unit
            }
        }

        ingestElement(root)
        return out
    }

    private fun JsonObject.str(field: String): String? {
        val prim = this[field] as? JsonPrimitive ?: return null
        return if (prim.isString) prim.content else null
    }

    internal fun fmtBytes(bytes: Long): String = when {
        bytes >= 1_048_576L -> "%.1f MB".format(Locale.US, bytes.toDouble() / 1_048_576.0)
        bytes >= 1024L -> "%.0f KB".format(Locale.US, bytes.toDouble() / 1024.0)
        else -> "$bytes B"
    }

    // ── Network operations (run on caller's IO dispatcher) ────────────────────

    /**
     * Fetch the 32-hex ring auth key from `GET $baseUrl/api/ring-key`, store it encrypted
     * in [RingKeyStore], and return ONLY a safe fingerprint status (`"Key imported (fp …)"`).
     */
    fun importKeyFromHub(context: Context): Result<String> {
        val baseUrl = normalizeAndValidateHubUrl(serverUrl(context))
            ?: return failAndRecord(context, "invalid Manzi hub URL")
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(context, "$baseUrl/api/ring-key", "GET")
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return failAndRecord(context, AUTH_REJECTED_ERROR)
            }
            if (code !in 200..299) {
                return failAndRecord(context, "key import failed (HTTP $code)")
            }
            val body = readBodyUtf8(conn)
            val key = parseRingKeyResponse(body)
                ?: return failAndRecord(context, "hub did not return a valid 32 character hex ring key")

            RingKeyStore.save(context, key)
            val fp = secretFingerprint(key)
            val status = "Key imported (fp $fp)"
            Diagnostics.log(TAG, "ring key imported from $baseUrl (fp $fp)")
            recordStatus(context, status, succeeded = true)
            Result.success(status)
        } catch (t: Throwable) {
            // Never include response bodies in exceptions/logs for the key endpoint.
            failAndRecord(context, "key import failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Stream `GET $baseUrl/api/db/export` to a staging file, verify the SQLite 3 header
     * and `PRAGMA integrity_check`, atomically swap it into [DB.file], best-effort pull
     * `/api/profile`, and clear [SummaryCache].
     */
    fun pullDatabaseFromHub(context: Context): Result<HubTransferSummary> {
        if (SyncEngine.isRunning()) {
            return failAndRecord(context, "can't pull while a ring sync is running; wait for it to finish")
        }
        val baseUrl = normalizeAndValidateHubUrl(serverUrl(context))
            ?: return failAndRecord(context, "invalid Manzi hub URL")
        if (!dbTransferInFlight.compareAndSet(false, true)) {
            return failAndRecord(context, "a Manzi database transfer is already in progress")
        }

        val tmp = File(context.filesDir, "oura.db.pull.tmp")
        var conn: HttpURLConnection? = null
        try {
            if (tmp.exists()) tmp.delete()
            conn = openConnection(context, "$baseUrl/api/db/export", "GET")
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return failAndRecord(context, AUTH_REJECTED_ERROR)
            }
            if (code !in 200..299) {
                val errBody = runCatching { readBodyUtf8(conn, 1024) }.getOrDefault("")
                val detail = parseHubImportResponse(errBody).error
                val msg = if (!detail.isNullOrBlank()) {
                    "pull failed (HTTP $code): $detail"
                } else {
                    "pull failed (HTTP $code)"
                }
                return failAndRecord(context, msg)
            }

            var totalBytes = 0L
            conn.inputStream.use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(IO_BUFFER_BYTES)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        totalBytes += n
                        if (totalBytes > MAX_FULL_DB_DOWNLOAD_BYTES) {
                            throw IllegalStateException("database exceeds 128 MB safety ceiling")
                        }
                        output.write(buf, 0, n)
                    }
                    output.flush()
                    runCatching { output.fd.sync() }
                }
            }

            val header = readHeaderBytes(tmp)
            if (!isValidSqliteHeader(header)) {
                return failAndRecord(context, "pull rejected: response is not a valid SQLite 3 database")
            }

            val eventCount = verifySqliteIntegrityAndCountEvents(tmp)
                .getOrElse { err ->
                    return failAndRecord(context, "pull rejected: ${err.message ?: "integrity check failed"}")
                }

            val swapped = SyncEngine.withExclusiveDbAccess {
                for (suffix in listOf("-wal", "-shm", "-journal")) {
                    File(context.filesDir, DB.FILE + suffix).takeIf { it.exists() }?.delete()
                }
                atomicReplace(tmp, DB.file(context))
                true
            }
            if (swapped != true) {
                return failAndRecord(context, "pull aborted: a ring sync started during download")
            }
            SummaryCache.clear(context)

            // Best-effort profile pull; failure never invalidates a completed DB pull.
            pullProfileBestEffort(context, baseUrl)

            val summary = HubTransferSummary(
                ok = true,
                bytes = totalBytes,
                events = eventCount,
                error = null,
            )
            val eventsNote = eventCount?.let { " · $it events" } ?: ""
            val status = "pulled ${fmtBytes(totalBytes)}$eventsNote from hub"
            Diagnostics.log(TAG, "$status ($baseUrl)")
            recordStatus(context, status, succeeded = true)
            return Result.success(summary)
        } catch (t: Throwable) {
            return failAndRecord(context, "pull failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(context.filesDir, "oura.db.pull.tmp$suffix").takeIf { it.exists() }?.delete()
            }
            dbTransferInFlight.set(false)
        }
    }

    /**
     * Incrementally push new raw events via `GET /api/events/watermark` -> chunked
     * `Core.exportEventsDelta` -> `POST /api/events/sync`. Falls back to full snapshot
     * upload (`POST /api/db/import`) only when the hub returns HTTP 404 (older server).
     */
    fun pushDatabaseToHub(context: Context): Result<HubTransferSummary> {
        if (SyncEngine.isRunning()) {
            return failAndRecord(context, "can't push while a ring sync is running; wait for it to finish")
        }
        val dbFile = DB.file(context)
        if (!dbFile.exists() || dbFile.length() == 0L) {
            return failAndRecord(context, "no local synced database yet; sync your ring or pull from Manzi first")
        }
        val baseUrl = normalizeAndValidateHubUrl(serverUrl(context))
            ?: return failAndRecord(context, "invalid Manzi hub URL")
        if (!dbTransferInFlight.compareAndSet(false, true)) {
            return failAndRecord(context, "a Manzi database transfer is already in progress")
        }

        try {
            var wmConn: HttpURLConnection? = null
            val watermark = try {
                wmConn = openConnection(context, "$baseUrl/api/events/watermark", "GET")
                val code = wmConn.responseCode
                when (code) {
                    HttpURLConnection.HTTP_NOT_FOUND -> {
                        wmConn.disconnect()
                        wmConn = null
                        return pushFullDatabaseSnapshotToHub(context, dbFile, baseUrl)
                    }
                    HttpURLConnection.HTTP_UNAUTHORIZED -> return failAndRecord(context, AUTH_REJECTED_ERROR)
                    in 200..299 -> readBodyUtf8(wmConn)
                    else -> return failAndRecord(context, "push watermark check failed (HTTP $code)")
                }
            } finally {
                wmConn?.disconnect()
            }

            val wmObj = SummaryJson.parseToJsonElement(watermark) as? JsonObject
                ?: return failAndRecord(context, "push failed: invalid watermark JSON")
            val remoteCu = wmObj.longField("last_captured_unix") ?: wmObj.longField("max_captured_unix") ?: 0L
            // Remote AUTOINCREMENT events.id may not match local IDs; overlap by 5s (INSERT OR IGNORE is idempotent).
            var cursorCu = if (remoteCu > 0L) (remoteCu - 5L).coerceAtLeast(0L) else 0L
            var cursorId = 0L
            val hubTotal = wmObj.longField("total_events") ?: 0L

            var sentBytes = 0L
            var totalInserted = 0L
            var totalDupes = 0L
            var finalHubTotal: Long? = hubTotal.takeIf { it > 0L }

            for (batch in 0 until MAX_DELTA_BATCHES) {
                val deltaJson = Core.exportEventsDelta(dbFile.absolutePath, cursorCu, cursorId, DELTA_BATCH_LIMIT)
                val deltaObj = SummaryJson.parseToJsonElement(deltaJson) as? JsonObject
                    ?: return failAndRecord(context, "push failed: invalid local delta export")
                if ((deltaObj["ok"] as? JsonPrimitive)?.content == "false") {
                    val err = deltaObj.str("error") ?: "delta export error"
                    return failAndRecord(context, "push failed: $err")
                }
                val eventsArr = deltaObj["events"] as? JsonArray ?: JsonArray(emptyList())
                val hasMore = (deltaObj["has_more"] as? JsonPrimitive)?.content == "true"
                val nextCu = deltaObj.longField("next_after_captured_unix") ?: cursorCu
                val nextId = deltaObj.longField("next_after_id") ?: cursorId

                if (eventsArr.isEmpty() && batch > 0) break
                if (eventsArr.isEmpty() && (deltaObj["phone_anchors"] as? JsonArray).isNullOrEmpty()) break

                val payloadBytes = deltaJson.toByteArray(Charsets.UTF_8)
                sentBytes += payloadBytes.size.toLong()
                var postConn: HttpURLConnection? = null
                val respBody = try {
                    postConn = openConnection(context, "$baseUrl/api/events/sync", "POST").apply {
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setFixedLengthStreamingMode(payloadBytes.size)
                    }
                    postConn.outputStream.use { out ->
                        out.write(payloadBytes)
                        out.flush()
                    }
                    val postCode = postConn.responseCode
                    if (postCode == HttpURLConnection.HTTP_UNAUTHORIZED) {
                        return failAndRecord(context, AUTH_REJECTED_ERROR)
                    }
                    val body = runCatching { readBodyUtf8(postConn) }.getOrDefault("")
                    if (postCode !in 200..299) {
                        val detail = parseHubImportResponse(body).error?.takeIf { it.isNotBlank() } ?: "HTTP $postCode"
                        return failAndRecord(context, "push failed: $detail")
                    }
                    body
                } finally {
                    postConn?.disconnect()
                }

                val respObj = SummaryJson.parseToJsonElement(respBody) as? JsonObject
                    ?: return failAndRecord(context, "push failed: invalid sync response JSON")
                if ((respObj["ok"] as? JsonPrimitive)?.content == "false") {
                    val detail = respObj.str("error") ?: "sync rejected"
                    return failAndRecord(context, "push failed: $detail")
                }
                totalInserted += respObj.longField("inserted_events") ?: 0L
                totalDupes += respObj.longField("duplicate_events") ?: 0L
                respObj.longField("total_events")?.let { finalHubTotal = it }

                if (!hasMore || (nextCu == cursorCu && nextId == cursorId)) break
                cursorCu = nextCu
                cursorId = nextId
            }

            val summary = HubTransferSummary(
                ok = true,
                bytes = sentBytes,
                events = finalHubTotal,
                error = null,
            )
            val status = if (totalInserted > 0L) {
                "delta pushed +$totalInserted events (${fmtBytes(sentBytes)})"
            } else if (totalDupes > 0L) {
                "hub up to date ($totalDupes already synced)"
            } else {
                "hub up to date (0 new events)"
            }
            Diagnostics.log(TAG, "$status ($baseUrl)")
            recordStatus(context, status, succeeded = true)
            return Result.success(summary)
        } catch (t: Throwable) {
            return failAndRecord(context, "push failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            dbTransferInFlight.set(false)
        }
    }

    /**
     * Incrementally pull new raw events from `GET /api/events/delta` and merge them into the
     * local database via `Core.mergeEventsDelta` (`INSERT OR IGNORE`).
     */
    fun pullDeltaFromHub(context: Context): Result<HubTransferSummary> {
        if (SyncEngine.isRunning()) {
            return failAndRecord(context, "can't pull delta while a ring sync is running")
        }
        val baseUrl = normalizeAndValidateHubUrl(serverUrl(context))
            ?: return failAndRecord(context, "invalid Manzi hub URL")
        if (!dbTransferInFlight.compareAndSet(false, true)) {
            return failAndRecord(context, "a Manzi database transfer is already in progress")
        }
        try {
            val dbFile = DB.file(context)
            var cursorCu = 0L
            var cursorId = 0L
            if (dbFile.isFile && dbFile.length() >= SQLITE_HEADER_MIN_BYTES) {
                runCatching {
                    SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                        db.rawQuery(
                            "SELECT COALESCE(MAX(captured_unix), 0) FROM events",
                            null,
                        ).use { c ->
                            if (c.moveToFirst()) {
                                val localCu = c.getLong(0)
                                cursorCu = if (localCu > 0L) (localCu - 5L).coerceAtLeast(0L) else 0L
                            }
                        }
                    }
                }
            }

            var receivedBytes = 0L
            var totalInserted = 0L
            var finalLocalTotal: Long? = null

            for (batch in 0 until MAX_DELTA_BATCHES) {
                var conn: HttpURLConnection? = null
                val body = try {
                    val url = "$baseUrl/api/events/delta?after_captured_unix=$cursorCu&after_id=$cursorId&limit=$DELTA_BATCH_LIMIT"
                    conn = openConnection(context, url, "GET")
                    val code = conn.responseCode
                    when (code) {
                        HttpURLConnection.HTTP_UNAUTHORIZED -> return failAndRecord(context, AUTH_REJECTED_ERROR)
                        in 200..299 -> readBodyUtf8(conn, MAX_DELTA_RESPONSE_BYTES)
                        else -> return failAndRecord(context, "delta pull failed (HTTP $code)")
                    }
                } finally {
                    conn?.disconnect()
                }
                receivedBytes += body.toByteArray(Charsets.UTF_8).size.toLong()
                val deltaObj = SummaryJson.parseToJsonElement(body) as? JsonObject
                    ?: return failAndRecord(context, "delta pull failed: invalid JSON")
                val eventsArr = deltaObj["events"] as? JsonArray ?: JsonArray(emptyList())
                val hasMore = (deltaObj["has_more"] as? JsonPrimitive)?.content == "true"
                val nextCu = deltaObj.longField("next_after_captured_unix") ?: cursorCu
                val nextId = deltaObj.longField("next_after_id") ?: cursorId

                if (eventsArr.isEmpty() && batch > 0) break
                val mergeRes = SyncEngine.withExclusiveDbAccess {
                    Core.mergeEventsDelta(dbFile.absolutePath, body)
                } ?: return failAndRecord(context, "delta pull aborted: ring sync started")

                val mergeObj = SummaryJson.parseToJsonElement(mergeRes) as? JsonObject
                    ?: return failAndRecord(context, "delta pull failed: invalid merge response")
                if ((mergeObj["ok"] as? JsonPrimitive)?.content == "false") {
                    return failAndRecord(context, "delta pull failed: ${mergeObj.str("error") ?: "merge error"}")
                }
                totalInserted += mergeObj.longField("inserted_events") ?: 0L
                mergeObj.longField("total_events")?.let { finalLocalTotal = it }

                if (!hasMore || (nextCu == cursorCu && nextId == cursorId)) break
                cursorCu = nextCu
                cursorId = nextId
            }

            if (totalInserted > 0L) {
                SummaryCache.clear(context)
            }
            val summary = HubTransferSummary(ok = true, bytes = receivedBytes, events = finalLocalTotal)
            val status = "delta pulled +$totalInserted events (${fmtBytes(receivedBytes)})"
            Diagnostics.log(TAG, "$status ($baseUrl)")
            recordStatus(context, status, succeeded = true)
            return Result.success(summary)
        } catch (t: Throwable) {
            return failAndRecord(context, "delta pull failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            dbTransferInFlight.set(false)
        }
    }

    private fun pushFullDatabaseSnapshotToHub(
        context: Context,
        dbFile: File,
        baseUrl: String,
    ): Result<HubTransferSummary> {
        val snapshot = File(context.cacheDir, "oura-push-snapshot.db")
        var conn: HttpURLConnection? = null
        return try {
            createCleanSnapshot(dbFile, snapshot)
            val header = readHeaderBytes(snapshot)
            if (!isValidSqliteHeader(header)) {
                return failAndRecord(context, "push aborted: local database snapshot has invalid SQLite header")
            }

            val snapshotBytes = snapshot.length()
            conn = openConnection(context, "$baseUrl/api/db/import", "POST").apply {
                doOutput = true
                setRequestProperty("Content-Type", "application/octet-stream")
                setFixedLengthStreamingMode(snapshotBytes)
            }

            FileInputStream(snapshot).use { input ->
                conn.outputStream.use { output ->
                    val buf = ByteArray(IO_BUFFER_BYTES)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                    }
                    output.flush()
                }
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return failAndRecord(context, AUTH_REJECTED_ERROR)
            }
            val body = runCatching { readBodyUtf8(conn) }.getOrDefault("")
            val parsed = parseHubImportResponse(body)
            if (code !in 200..299 || !parsed.ok) {
                val detail = parsed.error?.takeIf { it.isNotBlank() } ?: "HTTP $code"
                return failAndRecord(context, "push failed: $detail")
            }

            val finalBytes = if (parsed.bytes > 0L) parsed.bytes else snapshotBytes
            val summary = parsed.copy(ok = true, bytes = finalBytes, error = null)
            val eventsNote = summary.events?.let { " · $it events" } ?: ""
            val status = "pushed ${fmtBytes(finalBytes)}$eventsNote to hub"
            Diagnostics.log(TAG, "$status ($baseUrl)")
            recordStatus(context, status, succeeded = true)
            Result.success(summary)
        } catch (t: Throwable) {
            failAndRecord(context, "push failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
            if (snapshot.exists()) snapshot.delete()
        }
    }

    private fun JsonObject.longField(field: String): Long? {
        val prim = this[field] as? JsonPrimitive ?: return null
        return prim.content.toLongOrNull()
    }

    /**
     * Fetches and caches `GET $baseUrl/api/papers` (in memory + `cacheDir/papers/papers-index-cache.json`)
     * using the configured hub URL and Keystore-backed HTTP Basic Auth credentials.
     */
    fun fetchPapersIndex(
        context: Context,
        forceRefresh: Boolean = false,
        nowMs: Long = System.currentTimeMillis(),
    ): Map<String, HubPaperEntry> {
        val baseUrl = normalizeAndValidateHubUrl(serverUrl(context)) ?: return emptyMap()
        synchronized(papersLock) {
            val mem = cachedPapersByNormKey
            if (!forceRefresh && mem != null && cachedPapersHubUrl == baseUrl && nowMs - cachedPapersAtMs in 0 until PAPERS_CACHE_TTL_MS) {
                return mem
            }
        }

        val cacheDir = File(context.cacheDir, "papers")
        val diskFile = File(cacheDir, PAPERS_INDEX_CACHE_FILE)
        var conn: HttpURLConnection? = null
        try {
            conn = openConnection(context, "$baseUrl/api/papers", "GET")
            if (conn.responseCode in 200..299) {
                val body = readBodyUtf8(conn)
                val parsed = parsePapersIndex(body)
                if (parsed.isNotEmpty()) {
                    runCatching {
                        if (!cacheDir.exists()) cacheDir.mkdirs()
                        diskFile.writeText(body, Charsets.UTF_8)
                    }
                }
                synchronized(papersLock) {
                    cachedPapersByNormKey = parsed
                    cachedPapersAtMs = nowMs
                    cachedPapersHubUrl = baseUrl
                }
                return parsed
            }
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "papers index fetch skipped: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }

        // Offline fallback to cached disk index when available.
        val fromDisk = runCatching {
            if (diskFile.isFile && diskFile.length() in 2..MAX_JSON_RESPONSE_BYTES.toLong()) {
                parsePapersIndex(diskFile.readText(Charsets.UTF_8))
            } else {
                emptyMap()
            }
        }.getOrDefault(emptyMap())

        if (fromDisk.isNotEmpty()) {
            synchronized(papersLock) {
                cachedPapersByNormKey = fromDisk
                cachedPapersAtMs = nowMs
                cachedPapersHubUrl = baseUrl
            }
        }
        return fromDisk
    }

    fun lookupCachedPaper(
        context: Context,
        citationKey: String,
    ): HubPaperEntry? {
        val index = fetchPapersIndex(context, forceRefresh = false)
        return index[normalizePaperKey(citationKey)]
    }

    /**
     * Streams an `"open_pdf"` paper from the Manzi hub into [destFile], verifying the `%PDF-`
     * magic header before atomically replacing [destFile].
     */
    fun downloadPaperPdf(
        context: Context,
        entry: HubPaperEntry,
        destFile: File,
    ): Result<File> {
        val baseUrl = normalizeAndValidateHubUrl(serverUrl(context))
            ?: return Result.failure(IllegalStateException("invalid hub URL"))
        val filename = entry.filename?.let(::sanitizePaperFilename)
            ?: return Result.failure(IllegalStateException("paper entry has no PDF filename"))
        val encodedName = URLEncoder.encode(filename, Charsets.UTF_8.name()).replace("+", "%20")

        val candidates = LinkedHashSet<String>()
        entry.pdfUrl?.let { rawUrl ->
            if (rawUrl.startsWith("/")) {
                candidates.add("$baseUrl$rawUrl")
            } else {
                normalizeAndValidateHubUrl(rawUrl)?.let { candidates.add(it) }
            }
        }
        entry.path?.takeIf { it.startsWith("/") }?.let { candidates.add("$baseUrl$it") }
        candidates.add("$baseUrl/api/papers/$encodedName")
        candidates.add("$baseUrl/api/papers/file/$encodedName")
        candidates.add("$baseUrl/papers/$encodedName")

        val parent = destFile.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val tmp = File(parent ?: context.cacheDir, "${destFile.name}.download.tmp")

        for (candidateUrl in candidates) {
            var conn: HttpURLConnection? = null
            try {
                if (tmp.exists()) tmp.delete()
                val sameOrigin = candidateUrl.startsWith("$baseUrl/")
                conn = if (sameOrigin) {
                    openConnection(context, candidateUrl, "GET")
                } else {
                    (URL(candidateUrl).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        instanceFollowRedirects = false
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS
                        useCaches = false
                    }
                }
                if (conn.responseCode in 200..299) {
                    var written = 0L
                    conn.inputStream.use { input ->
                        FileOutputStream(tmp).use { output ->
                            val buf = ByteArray(IO_BUFFER_BYTES)
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                written += n
                                if (written > MAX_PDF_BYTES) {
                                    throw IllegalStateException("PDF exceeds 48 MB safety ceiling")
                                }
                                output.write(buf, 0, n)
                            }
                            output.flush()
                        }
                    }
                    val head = readPrefixBytes(tmp, PDF_HEADER_MIN_BYTES)
                    if (isValidPdfHeader(head)) {
                        atomicReplace(tmp, destFile)
                        return Result.success(destFile)
                    }
                }
            } catch (_: Throwable) {
                // Try next candidate route on the hub.
            } finally {
                conn?.disconnect()
                if (tmp.exists()) runCatching { tmp.delete() }
            }
        }
        return Result.failure(IllegalStateException("PDF unavailable on hub for ${entry.key}"))
    }

    internal fun readPrefixBytes(file: File, count: Int): ByteArray {
        if (!file.isFile || file.length() <= 0L || count <= 0) return ByteArray(0)
        val target = minOf(file.length(), count.toLong()).toInt()
        val buf = ByteArray(target)
        var offset = 0
        FileInputStream(file).use { input ->
            while (offset < target) {
                val n = input.read(buf, offset, target - offset)
                if (n <= 0) break
                offset += n
            }
        }
        return if (offset == target) buf else buf.copyOf(offset)
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    private fun openConnection(context: Context, url: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            useCaches = false
            setRequestProperty(DASH_HEADER_NAME, DASH_HEADER_VALUE)
            authHeader(context)?.let { setRequestProperty("Authorization", it) }
        }

    private fun readBodyUtf8(conn: HttpURLConnection, maxBytes: Int = MAX_JSON_RESPONSE_BYTES): String {
        val stream = try {
            if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        } catch (_: Exception) {
            conn.errorStream
        } ?: return ""
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var remaining = maxBytes
            while (remaining > 0) {
                val n = input.read(buf, 0, minOf(buf.size, remaining))
                if (n <= 0) break
                out.write(buf, 0, n)
                remaining -= n
            }
            out.toString(Charsets.UTF_8.name())
        }
    }

    private fun readHeaderBytes(file: File): ByteArray {
        if (!file.exists() || file.length() < SQLITE_HEADER_MIN_BYTES) return ByteArray(0)
        val header = ByteArray(SQLITE_HEADER_MIN_BYTES)
        var offset = 0
        FileInputStream(file).use { input ->
            while (offset < header.size) {
                val n = input.read(header, offset, header.size - offset)
                if (n <= 0) break
                offset += n
            }
        }
        return if (offset == header.size) header else header.copyOf(offset)
    }

    private fun verifySqliteIntegrityAndCountEvents(file: File): Result<Long?> = try {
        SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            val checkResult = db.rawQuery("PRAGMA integrity_check", null).use { cursor ->
                if (!cursor.moveToFirst()) {
                    "empty integrity_check result"
                } else {
                    val first = cursor.getString(0) ?: ""
                    if (first.equals("ok", ignoreCase = true) && !cursor.moveToNext()) {
                        null
                    } else {
                        first.take(120).ifEmpty { "SQLite integrity_check failed" }
                    }
                }
            }
            if (checkResult != null) {
                Result.failure(IllegalStateException("SQLite integrity check failed: $checkResult"))
            } else {
                val events = runCatching {
                    db.rawQuery("SELECT COUNT(*) FROM events", null).use { c ->
                        if (c.moveToFirst()) c.getLong(0) else null
                    }
                }.getOrNull()
                Result.success(events)
            }
        }
    } catch (t: Throwable) {
        Result.failure(IllegalStateException("could not verify SQLite database: ${t.message ?: t.javaClass.simpleName}", t))
    }

    private fun createCleanSnapshot(src: File, dst: File) {
        if (dst.exists()) dst.delete()
        val escaped = dst.absolutePath.replace("'", "''")
        val vacuumOk = try {
            SQLiteDatabase.openDatabase(src.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("VACUUM INTO '$escaped'")
            }
            dst.exists() && dst.length() >= SQLITE_HEADER_MIN_BYTES
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "VACUUM INTO fallback (${t.message ?: t.javaClass.simpleName}): checkpoint + copy")
            if (dst.exists()) dst.delete()
            false
        }
        if (!vacuumOk) {
            SQLiteDatabase.openDatabase(src.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
                    cursor.moveToFirst()
                }
            }
            src.copyTo(dst, overwrite = true)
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

    private fun pullProfileBestEffort(context: Context, baseUrl: String) {
        var conn: HttpURLConnection? = null
        try {
            conn = openConnection(context, "$baseUrl/api/profile", "GET")
            if (conn.responseCode !in 200..299) return
            val body = readBodyUtf8(conn)
            if (body.isBlank()) return
            val element = SummaryJson.parseToJsonElement(body)
            if (element !is JsonObject || element.containsKey("error")) return
            val profile = SummaryJson.decodeFromString(Profile.serializer(), body)
            val hasFields = profile.sex != null ||
                profile.age != null ||
                profile.heightM != null ||
                profile.weightKg != null ||
                profile.ringSize != null
            if (hasFields) {
                ProfileStore.save(context, profile)
                Diagnostics.log(TAG, "profile synced from $baseUrl")
            }
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "optional profile fetch skipped: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    private fun <T> failAndRecord(context: Context, message: String): Result<T> {
        Diagnostics.log(TAG, message)
        recordStatus(context, message, succeeded = false)
        return Result.failure(IllegalStateException(message))
    }

    private fun isAllowedCleartextHost(host: String): Boolean {
        return host == "localhost" || host == "127.0.0.1"
    }
}

// Top-level convenience delegates for direct imports and JVM unit tests.
fun buildBasicAuthHeader(username: String, password: String): String? =
    ManziSync.buildBasicAuthHeader(username, password)
fun normalizeAndValidateHubUrl(raw: String): String? = ManziSync.normalizeAndValidateHubUrl(raw)
fun isValidSqliteHeader(bytes: ByteArray): Boolean = ManziSync.isValidSqliteHeader(bytes)
fun parseRingKeyResponse(json: String): String? = ManziSync.parseRingKeyResponse(json)
fun parseHubImportResponse(json: String): HubTransferSummary = ManziSync.parseHubImportResponse(json)
fun isValidPdfHeader(bytes: ByteArray): Boolean = ManziSync.isValidPdfHeader(bytes)
fun parsePapersIndex(json: String): Map<String, HubPaperEntry> = ManziSync.parsePapersIndex(json)
