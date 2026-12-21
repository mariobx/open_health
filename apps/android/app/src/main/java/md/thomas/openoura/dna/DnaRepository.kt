package md.thomas.openoura.dna

import android.content.Context
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import md.thomas.openoura.data.SummaryJson
import md.thomas.openoura.diag.Diagnostics
import md.thomas.openoura.homelab.ManziSync
import md.thomas.openoura.homelab.normalizeAndValidateHubUrl
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

// ── Wire models matching the oura-dna HTTP API on the user's homelab LXC ──────

/**
 * Decodes a JSON array of strings normally, while tolerating a single primitive or null
 * without failing report deserialization across minor server schema revisions.
 */
object LenientStringListSerializer : KSerializer<List<String>> {
    override val descriptor: SerialDescriptor =
        ListSerializer(String.serializer()).descriptor

    override fun serialize(encoder: Encoder, value: List<String>) {
        encoder.encodeSerializableValue(ListSerializer(String.serializer()), value)
    }

    override fun deserialize(decoder: Decoder): List<String> {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return decoder.decodeSerializableValue(ListSerializer(String.serializer()))
        return when (val element = jsonDecoder.decodeJsonElement()) {
            is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            is JsonPrimitive -> element.contentOrNull?.takeIf { it.isNotBlank() }?.let(::listOf) ?: emptyList()
            else -> emptyList()
        }
    }
}

@Serializable
data class DnaGenomeFile(
    val name: String = "",
    val size: Long = 0L,
    val kind: String = "",
    val scoreable: Boolean = false,
)

@Serializable
data class DnaAvailableScore(
    val key: String = "",
    val source: String = "",
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val variants: Int = 0,
    @SerialName("weight_type") val weightType: String? = null,
)

@Serializable
data class DnaFilesResponse(
    @SerialName("catalog_ok") val catalogOk: Boolean = false,
    val genomes: List<DnaGenomeFile> = emptyList(),
    val scores: List<DnaAvailableScore> = emptyList(),
    val error: String? = null,
)

@Serializable
data class DnaGenoInterp(
    val label: String = "",
    val magnitude: String = "neutral", // "good" | "neutral" | "watch"
    val note: String? = null,
)

@Serializable
data class DnaTraitResult(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val rsid: String = "",
    val chrom: String? = null,
    val pos: Long? = null,
    val found: Boolean = false,
    @SerialName("no_call") val noCall: Boolean = false,
    val genotype: String? = null,
    val interp: DnaGenoInterp? = null,
    val note: String? = null,
    @SerialName("source_url") val sourceUrl: String? = null,
)

@Serializable
data class DnaScoreBand(
    val label: String = "",
    val magnitude: String = "neutral",
    val max: Double? = null,
)

@Serializable
data class DnaContributor(
    val rsid: String = "",
    @SerialName("effect_allele") val effectAllele: String = "",
    val weight: Double = 0.0,
    val dosage: Int = 0,
    val contribution: Double = 0.0,
)

@Serializable
data class DnaScoreResult(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    val source: String = "",
    @SerialName("trait_reported") val traitReported: String? = null,
    @SerialName("weight_type") val weightType: String? = null,
    @SerialName("genome_build") val genomeBuild: String? = null,
    val value: Double? = null,
    val metric: String? = null,
    val matched: Int = 0,
    val total: Int = 0,
    val ambiguous: Int = 0,
    val mismatched: Int = 0,
    val fraction: Double? = null,
    @SerialName("log_scaled") val logScaled: Boolean = false,
    val band: DnaScoreBand? = null,
    val note: String? = null,
    val contributors: List<DnaContributor> = emptyList(),
)

@Serializable
data class DnaReport(
    val file: String = "",
    val build: String? = null,
    @SerialName("traits_total") val traitsTotal: Int = 0,
    @SerialName("traits_missing") val traitsMissing: Int = 0,
    @Serializable(with = LenientStringListSerializer::class)
    @SerialName("applied_scores") val appliedScores: List<String> = emptyList(),
    val traits: List<DnaTraitResult> = emptyList(),
    val scores: List<DnaScoreResult> = emptyList(),
    val error: String? = null,
)

@Serializable
data class DnaLookupVariant(
    val rsid: String? = null,
    val chrom: String? = null,
    val pos: Long? = null,
    val ref: String? = null,
    val alt: String? = null,
    val key: String? = null,
    val alleles: List<String> = emptyList(),
    @SerialName("no_call") val noCall: Boolean = false,
)

@Serializable
data class DnaLookupAnnotation(
    val trait: String = "",
    val category: String = "",
    val interp: DnaGenoInterp? = null,
    val note: String? = null,
    @SerialName("source_url") val sourceUrl: String? = null,
)

@Serializable
data class DnaLookupResult(
    val found: Boolean = false,
    val variant: DnaLookupVariant? = null,
    val annotation: DnaLookupAnnotation? = null,
    val error: String? = null,
)

@Serializable
data class DnaFetchPgsRequest(
    @SerialName("pgs_id") val pgsId: String,
)

@Serializable
data class DnaFetchPgsResponse(
    val ok: Boolean? = null,
    val file: String? = null,
    val error: String? = null,
    val message: String? = null,
)

// ── Derived genetics synthesis (pure JVM-testable) ────────────────────────────

data class CategoryBreakdown(
    val category: String,
    val total: Int,
    val matched: Int,
    val good: Int,
    val neutral: Int,
    val watch: Int,
)

data class ApoeSynthesis(
    val haplotype: String,
    val magnitude: String, // "good" | "neutral" | "watch"
    val summary: String,
    val rs429358: String,
    val rs7412: String,
)

enum class MthfrStatus {
    NORMAL,
    SINGLE_HETEROZYGOUS,
    COMPOUND_HETEROZYGOUS,
    HOMOZYGOUS_C677T,
    HOMOZYGOUS_A1298C,
}

data class MthfrSynthesis(
    val status: MthfrStatus,
    val label: String,
    val magnitude: String, // "good" | "neutral" | "watch"
    val summary: String,
    val c677tGenotype: String,
    val a1298cGenotype: String,
    val c677tCopies: Int,
    val a1298cCopies: Int,
)

data class DnaInsights(
    val totalCount: Int,
    val matchedCount: Int,
    val missingCount: Int,
    val goodCount: Int,
    val neutralCount: Int,
    val watchCount: Int,
    val categoryCounts: Map<String, CategoryBreakdown>,
    val apoe: ApoeSynthesis?,
    val mthfr: MthfrSynthesis?,
    val watchHighlights: List<DnaTraitResult>,
    val notableStrengths: List<DnaTraitResult>,
)

// ── Repository: homelab client + private offline cache + synthesis ────────────

/**
 * Client and private offline cache for the homelab `oura-dna` service.
 *
 * All network traffic stays between the user's phone and their own Manzi `oura` hub
 * using Keystore-encrypted HTTP Basic Auth and `X-Oura-Dash: 1`. Diagnostics logs
 * record only aggregate counts — never credentials, rsIDs, or personal genotypes.
 */
object DnaRepository {
    private const val TAG = "dna"
    private const val CACHE_FILE = "dna-cache.json"
    private const val DASH_HEADER_NAME = "X-Oura-Dash"
    private const val DASH_HEADER_VALUE = "1"
    private const val AUTH_REJECTED_ERROR =
        "hub rejected login (401): check hub username and password in Sync"
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 45_000
    private const val PGS_FETCH_TIMEOUT_MS = 60_000
    private const val MAX_SMALL_JSON_BYTES = 512 * 1024
    private const val MAX_REPORT_JSON_BYTES = 4 * 1024 * 1024

    private val PGS_ID_REGEX = Regex("^PGS\\d{6,9}$")

    /** Inherits [SummaryJson] settings and coerces explicit JSON nulls to Kotlin defaults. */
    internal val DnaJson = Json(SummaryJson) {
        coerceInputValues = true
    }

    private val PREFERRED_CATEGORY_ORDER = listOf(
        "sleep",
        "athletic",
        "nutrition",
        "cardio",
        "neuro",
        "pharma",
        "traits",
        "immune",
    )

    // ── Pure JVM-testable synthesis & parsers ─────────────────────────────────

    fun isValidPgsId(raw: String): Boolean = PGS_ID_REGEX.matches(raw.trim())

    fun normalizePgsId(raw: String): String? {
        val candidate = raw.trim().uppercase(Locale.US)
        return candidate.takeIf { PGS_ID_REGEX.matches(it) }
    }

    fun normalizeMagnitude(raw: String?): String = when (raw?.trim()?.lowercase(Locale.US)) {
        "good", "favorable", "protective" -> "good"
        "watch", "elevated", "caution", "bad", "alert", "risk" -> "watch"
        else -> "neutral"
    }

    fun parseFilesResponse(json: String): DnaFilesResponse =
        DnaJson.decodeFromString(DnaFilesResponse.serializer(), json)

    fun parseReportResponse(json: String): DnaReport =
        DnaJson.decodeFromString(DnaReport.serializer(), json)

    fun parseLookupResponse(json: String): DnaLookupResult =
        DnaJson.decodeFromString(DnaLookupResult.serializer(), json)

    fun parseFetchPgsResponse(json: String): DnaFetchPgsResponse =
        DnaJson.decodeFromString(DnaFetchPgsResponse.serializer(), json)

    fun buildReportUrl(baseUrl: String, fileName: String, scoreKeys: List<String>): String {
        val cleanBase = baseUrl.trimEnd('/')
        val encodedFile = encodeQueryValue(fileName)
        val cleanScores = scoreKeys.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        return if (cleanScores.isEmpty()) {
            "$cleanBase/api/dna/report?file=$encodedFile"
        } else {
            "$cleanBase/api/dna/report?file=$encodedFile&scores=${encodeQueryValue(cleanScores.joinToString(","))}"
        }
    }

    fun buildLookupUrl(baseUrl: String, fileName: String, query: String): String {
        val cleanBase = baseUrl.trimEnd('/')
        return "$cleanBase/api/dna/lookup?file=${encodeQueryValue(fileName)}&q=${encodeQueryValue(query)}"
    }

    /**
     * Synthesizes aggregate counts, per-category breakdowns, watch/good highlight lists,
     * APOE haplotype (rs429358 + rs7412), and MTHFR methylation compound status
     * (rs1801133 C677T + rs1801131 A1298C) from a decoded [DnaReport].
     */
    fun deriveInsights(report: DnaReport): DnaInsights {
        val matchedTraits = report.traits.filter { it.found && !it.noCall }
        val totalCount = if (report.traits.isNotEmpty()) report.traits.size else report.traitsTotal.coerceAtLeast(0)
        val matchedCount = matchedTraits.size
        val missingCount = if (report.traits.isNotEmpty()) {
            report.traits.size - matchedCount
        } else {
            report.traitsMissing.coerceAtLeast(0)
        }

        var goodCount = 0
        var neutralCount = 0
        var watchCount = 0
        val watchList = ArrayList<DnaTraitResult>()
        val goodList = ArrayList<DnaTraitResult>()

        for (trait in matchedTraits) {
            when (normalizeMagnitude(trait.interp?.magnitude)) {
                "good" -> {
                    goodCount++
                    goodList.add(trait)
                }
                "watch" -> {
                    watchCount++
                    watchList.add(trait)
                }
                else -> neutralCount++
            }
        }

        val grouped = report.traits.groupBy { it.category.trim().ifEmpty { "Other" } }
        val sortedCategories = grouped.keys.sortedWith(
            compareBy<String> { cat ->
                val idx = PREFERRED_CATEGORY_ORDER.indexOf(cat.lowercase(Locale.US))
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenBy { it.lowercase(Locale.US) }
        )

        val categoryCounts = LinkedHashMap<String, CategoryBreakdown>(sortedCategories.size)
        for (cat in sortedCategories) {
            val items = grouped.getValue(cat)
            val catMatched = items.filter { it.found && !it.noCall }
            val catGood = catMatched.count { normalizeMagnitude(it.interp?.magnitude) == "good" }
            val catWatch = catMatched.count { normalizeMagnitude(it.interp?.magnitude) == "watch" }
            val catNeutral = catMatched.size - catGood - catWatch
            categoryCounts[cat] = CategoryBreakdown(
                category = cat,
                total = items.size,
                matched = catMatched.size,
                good = catGood,
                neutral = catNeutral,
                watch = catWatch,
            )
        }

        val rs429358 = findMatchedGenotype(report.traits, "rs429358")
        val rs7412 = findMatchedGenotype(report.traits, "rs7412")
        val rs1801133 = findMatchedGenotype(report.traits, "rs1801133")
        val rs1801131 = findMatchedGenotype(report.traits, "rs1801131")

        val traitComparator = compareBy<DnaTraitResult>(
            { it.category.lowercase(Locale.US) },
            { it.name.lowercase(Locale.US) },
            { it.rsid.lowercase(Locale.US) },
        )

        return DnaInsights(
            totalCount = totalCount,
            matchedCount = matchedCount,
            missingCount = missingCount,
            goodCount = goodCount,
            neutralCount = neutralCount,
            watchCount = watchCount,
            categoryCounts = categoryCounts,
            apoe = deriveApoe(rs429358, rs7412),
            mthfr = deriveMthfr(rs1801133, rs1801131),
            watchHighlights = watchList.sortedWith(traitComparator),
            notableStrengths = goodList.sortedWith(traitComparator),
        )
    }

    /**
     * Derives the classic APOE diplotype from unphased `rs429358` (Cys112Arg, T/C) and
     * `rs7412` (Arg158Cys, C/T) diploid genotypes on the genomic forward strand.
     */
    fun deriveApoe(rs429358: String?, rs7412: String?): ApoeSynthesis? {
        val g429 = normalizeDiploid(rs429358) ?: return null
        val g7412 = normalizeDiploid(rs7412) ?: return null
        if (g429.any { it != 'C' && it != 'T' } || g7412.any { it != 'C' && it != 'T' }) {
            return null
        }

        return when (g429 to g7412) {
            "TT" to "TT" -> ApoeSynthesis(
                haplotype = "ε2/ε2",
                magnitude = "neutral",
                summary = "Two ε2 copies, usually linked with lower late onset Alzheimer's " +
                    "risk and lower LDL cholesterol. A small fraction of carriers can build up " +
                    "extra blood fats, so standard cholesterol blood work helps confirm.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "TT" to "CT" -> ApoeSynthesis(
                haplotype = "ε2/ε3",
                magnitude = "good",
                summary = "One protective ε2 copy paired with typical ε3, generally linked with lower " +
                    "late onset Alzheimer's risk and slightly lower average LDL cholesterol than ε3/ε3.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "TT" to "CC" -> ApoeSynthesis(
                haplotype = "ε3/ε3",
                magnitude = "neutral",
                summary = "Most common APOE pair (about 60% of people), linked with " +
                    "average baseline cholesterol and cognitive risk.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "CT" to "CT" -> ApoeSynthesis(
                haplotype = "ε2/ε4 (or ε1/ε3)",
                magnitude = "watch",
                summary = "Mixed letters at both rs429358 and rs7412. Standard consumer DNA chips " +
                    "cannot tell which parent each letter came from, so this is almost always ε2/ε4 " +
                    "(and very rarely ε1/ε3). ε2/ε4 pairs one ε4 risk copy with one ε2 copy, modestly raising risk above ε3/ε3.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "CT" to "CC" -> ApoeSynthesis(
                haplotype = "ε3/ε4",
                magnitude = "watch",
                summary = "One ε4 copy, linked with a larger LDL cholesterol rise from saturated fat " +
                    "and higher late onset Alzheimer's risk than ε3/ε3. Steady sleep, aerobic exercise, " +
                    "and keeping blood cholesterol in check pay off the most here.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "CC" to "CC" -> ApoeSynthesis(
                haplotype = "ε4/ε4",
                magnitude = "watch",
                summary = "Two ε4 copies, carrying the strongest common genetic link to " +
                    "late onset Alzheimer's and higher LDL cholesterol sensitivity. Genes do not set outcomes in stone, " +
                    "so tracking blood cholesterol, blood pressure, sleep, and exercise with a doctor is worthwhile.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "CT" to "TT" -> ApoeSynthesis(
                haplotype = "ε1/ε2",
                magnitude = "neutral",
                summary = "Rare APOE combination pairing ε2 with the uncommon ε1 copy.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "CC" to "CT" -> ApoeSynthesis(
                haplotype = "ε1/ε4",
                magnitude = "watch",
                summary = "Rare APOE combination pairing one ε4 copy with the uncommon ε1 copy.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            "CC" to "TT" -> ApoeSynthesis(
                haplotype = "ε1/ε1",
                magnitude = "neutral",
                summary = "Extremely rare two copy ε1 APOE result.",
                rs429358 = g429,
                rs7412 = g7412,
            )
            else -> null
        }
    }

    /**
     * Derives MTHFR compound methylation status from `rs1801133` (C677T) and `rs1801131` (A1298C).
     *
     * Handles both GRCh37/GRCh38 genomic forward-strand VCF alleles (`rs1801133`: G->A,
     * `rs1801131`: T->G) and minus/coding-strand nomenclature (`rs1801133`: C->T,
     * `rs1801131`: A->C), which occupy disjoint allele sets with zero strand ambiguity.
     */
    fun deriveMthfr(rs1801133: String?, rs1801131: String?): MthfrSynthesis? {
        val g677 = normalizeDiploid(rs1801133) ?: return null
        val g1298 = normalizeDiploid(rs1801131) ?: return null

        val c677tCopies = when {
            g677.all { it == 'G' || it == 'A' } -> g677.count { it == 'A' }
            g677.all { it == 'C' || it == 'T' } -> g677.count { it == 'T' }
            else -> return null
        }
        val a1298cCopies = when {
            g1298.all { it == 'T' || it == 'G' } -> g1298.count { it == 'G' }
            g1298.all { it == 'A' || it == 'C' } -> g1298.count { it == 'C' }
            else -> return null
        }

        return when {
            c677tCopies == 2 -> MthfrSynthesis(
                status = MthfrStatus.HOMOZYGOUS_C677T,
                label = "Homozygous C677T",
                magnitude = "watch",
                summary = "Two copies of MTHFR C677T (about 30% of normal folate enzyme speed). Can slow " +
                    "conversion of folate into its active form and raise blood homocysteine when folate or vitamin B2 " +
                    "intake is low. Folate rich leafy greens and active methylfolate are worth discussing with a doctor.",
                c677tGenotype = g677,
                a1298cGenotype = g1298,
                c677tCopies = c677tCopies,
                a1298cCopies = a1298cCopies,
            )
            c677tCopies == 1 && a1298cCopies >= 1 -> MthfrSynthesis(
                status = MthfrStatus.COMPOUND_HETEROZYGOUS,
                label = "Compound heterozygous (C677T + A1298C)",
                magnitude = "watch",
                summary = "One copy each of C677T and A1298C (about 50 to 60% of normal folate enzyme speed). " +
                    "Mildly slows folate activation; steady food intake of natural folate, vitamin B2, " +
                    "and vitamin B12 usually keeps blood homocysteine in a healthy range.",
                c677tGenotype = g677,
                a1298cGenotype = g1298,
                c677tCopies = c677tCopies,
                a1298cCopies = a1298cCopies,
            )
            c677tCopies == 1 -> MthfrSynthesis(
                status = MthfrStatus.SINGLE_HETEROZYGOUS,
                label = "Single heterozygous (C677T)",
                magnitude = "neutral",
                summary = "One copy of MTHFR C677T (about 65% of normal enzyme speed). Very common, " +
                    "with little standalone effect when you eat enough dietary folate.",
                c677tGenotype = g677,
                a1298cGenotype = g1298,
                c677tCopies = c677tCopies,
                a1298cCopies = a1298cCopies,
            )
            a1298cCopies == 1 -> MthfrSynthesis(
                status = MthfrStatus.SINGLE_HETEROZYGOUS,
                label = "Single heterozygous (A1298C)",
                magnitude = "neutral",
                summary = "One copy of MTHFR A1298C (about 80 to 90% of normal enzyme speed). Common " +
                    "variant with little standalone effect on folate or homocysteine.",
                c677tGenotype = g677,
                a1298cGenotype = g1298,
                c677tCopies = c677tCopies,
                a1298cCopies = a1298cCopies,
            )
            a1298cCopies == 2 -> MthfrSynthesis(
                status = MthfrStatus.HOMOZYGOUS_A1298C,
                label = "Homozygous A1298C",
                magnitude = "neutral",
                summary = "Two copies of MTHFR A1298C (about 60% of normal enzyme speed). Milder than " +
                    "two C677T copies and rarely raises homocysteine on its own.",
                c677tGenotype = g677,
                a1298cGenotype = g1298,
                c677tCopies = c677tCopies,
                a1298cCopies = a1298cCopies,
            )
            else -> MthfrSynthesis(
                status = MthfrStatus.NORMAL,
                label = "Normal (typical)",
                magnitude = "neutral",
                summary = "Neither C677T nor A1298C variant detected (about 100% typical MTHFR enzyme " +
                    "speed for activating folate).",
                c677tGenotype = g677,
                a1298cGenotype = g1298,
                c677tCopies = 0,
                a1298cCopies = 0,
            )
        }
    }

    // ── Private offline cache ─────────────────────────────────────────────────

    private fun cacheFile(context: Context): File = File(context.filesDir, CACHE_FILE)

    fun cachedAtMs(context: Context): Long? =
        cacheFile(context).takeIf { it.isFile && it.length() > 0L }?.lastModified()?.takeIf { it > 0L }

    fun loadCachedReport(context: Context): DnaReport? {
        val file = cacheFile(context)
        if (!file.isFile || file.length() == 0L) return null
        return try {
            val raw = file.readText(Charsets.UTF_8)
            parseReportResponse(raw).takeIf { it.error.isNullOrBlank() }
        } catch (_: Throwable) {
            null
        }
    }

    fun saveCachedReport(context: Context, report: DnaReport) {
        val dst = cacheFile(context)
        val tmp = File(context.filesDir, "$CACHE_FILE.tmp")
        try {
            val json = DnaJson.encodeToString(DnaReport.serializer(), report)
            tmp.writeText(json, Charsets.UTF_8)
            atomicReplace(tmp, dst)
        } catch (_: Throwable) {
            if (tmp.exists()) tmp.delete()
        }
    }

    fun clearCachedReport(context: Context) {
        cacheFile(context).takeIf { it.exists() }?.delete()
    }

    // ── Network operations (invoke on Dispatchers.IO) ─────────────────────────

    fun fetchFiles(context: Context): Result<DnaFilesResponse> {
        val baseUrl = normalizeAndValidateHubUrl(ManziSync.serverUrl(context))
            ?: return Result.failure(IllegalStateException("invalid Manzi hub URL; check Sync settings"))
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(context, "$baseUrl/api/dna/files", "GET")
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return Result.failure(IllegalStateException(AUTH_REJECTED_ERROR))
            }
            val body = readBodyUtf8(conn, MAX_SMALL_JSON_BYTES)
            if (code !in 200..299) {
                val detail = runCatching { parseFilesResponse(body).error }.getOrNull()
                val msg = if (!detail.isNullOrBlank()) {
                    "DNA catalog failed (HTTP $code): $detail"
                } else {
                    "DNA catalog failed (HTTP $code)"
                }
                return Result.failure(IllegalStateException(msg))
            }
            val parsed = parseFilesResponse(body)
            if (!parsed.error.isNullOrBlank()) {
                return Result.failure(IllegalStateException(parsed.error))
            }
            Result.success(parsed)
        } catch (t: Throwable) {
            Result.failure(
                IllegalStateException("DNA catalog failed: ${t.message ?: t.javaClass.simpleName}", t)
            )
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Fetches available genomes & scores from `/api/dna/files`, picks the first `scoreable`
     * genome (falling back to the first genome), evaluates ALL available built-in + PGS scores
     * via `/api/dna/report`, saves the decoded report to private offline cache, and returns it.
     */
    fun fetchFullReport(context: Context): Result<DnaReport> {
        val baseUrl = normalizeAndValidateHubUrl(ManziSync.serverUrl(context))
            ?: return Result.failure(IllegalStateException("invalid Manzi hub URL; check Sync settings"))

        val files = fetchFiles(context).getOrElse { return Result.failure(it) }
        val genome = files.genomes.firstOrNull { it.scoreable } ?: files.genomes.firstOrNull()
            ?: return Result.failure(IllegalStateException("no genome files available on hub"))

        val scoreKeys = files.scores.map { it.key.trim() }.filter { it.isNotEmpty() }.distinct()
        val url = buildReportUrl(baseUrl, genome.name, scoreKeys)

        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(context, url, "GET", readTimeoutMs = READ_TIMEOUT_MS)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return Result.failure(IllegalStateException(AUTH_REJECTED_ERROR))
            }
            val body = readBodyUtf8(conn, MAX_REPORT_JSON_BYTES)
            if (code !in 200..299) {
                val detail = runCatching { parseReportResponse(body).error }.getOrNull()
                val msg = if (!detail.isNullOrBlank()) {
                    "DNA report failed (HTTP $code): $detail"
                } else {
                    "DNA report failed (HTTP $code)"
                }
                return Result.failure(IllegalStateException(msg))
            }
            val report = parseReportResponse(body)
            if (!report.error.isNullOrBlank()) {
                return Result.failure(IllegalStateException(report.error))
            }
            saveCachedReport(context, report)
            val insights = deriveInsights(report)
            // Log aggregate counts only — never personal genotypes, rsIDs, or credentials.
            Diagnostics.log(
                TAG,
                "loaded ${insights.totalCount} traits (${insights.matchedCount} matched), " +
                    "${report.scores.size} scores",
            )
            Result.success(report)
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "report fetch failed: ${t.javaClass.simpleName}")
            Result.failure(
                IllegalStateException("DNA report failed: ${t.message ?: t.javaClass.simpleName}", t)
            )
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Queries a single rsID or `chrom:pos` across the full genome file on the user's `oura` LXC.
     */
    fun lookupSnp(context: Context, fileName: String, query: String): Result<DnaLookupResult> {
        val cleanFile = fileName.trim()
        if (cleanFile.isEmpty()) {
            return Result.failure(IllegalStateException("no active genome file loaded"))
        }
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) {
            return Result.failure(IllegalStateException("enter an rsID (e.g. rs4988235) or chr:pos"))
        }
        if (cleanQuery.length > 64 || cleanQuery.any { it.isISOControl() }) {
            return Result.failure(IllegalStateException("invalid lookup query"))
        }
        val baseUrl = normalizeAndValidateHubUrl(ManziSync.serverUrl(context))
            ?: return Result.failure(IllegalStateException("invalid Manzi hub URL; check Sync settings"))

        val url = buildLookupUrl(baseUrl, cleanFile, cleanQuery)
        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(context, url, "GET", readTimeoutMs = READ_TIMEOUT_MS)
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return Result.failure(IllegalStateException(AUTH_REJECTED_ERROR))
            }
            val body = readBodyUtf8(conn, MAX_SMALL_JSON_BYTES)
            if (code !in 200..299) {
                val detail = runCatching { parseLookupResponse(body).error }.getOrNull()
                val msg = if (!detail.isNullOrBlank()) {
                    "SNP lookup failed (HTTP $code): $detail"
                } else {
                    "SNP lookup failed (HTTP $code)"
                }
                return Result.failure(IllegalStateException(msg))
            }
            val parsed = parseLookupResponse(body)
            if (!parsed.error.isNullOrBlank()) {
                return Result.failure(IllegalStateException(parsed.error))
            }
            Diagnostics.log(TAG, "SNP lookup completed (found=${parsed.found})")
            Result.success(parsed)
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "SNP lookup failed: ${t.javaClass.simpleName}")
            Result.failure(
                IllegalStateException("SNP lookup failed: ${t.message ?: t.javaClass.simpleName}", t)
            )
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Requests the user's `oura` LXC to download a public EBI PGS Catalog score definition
     * (`^PGS\d{6}$`). Zero personal DNA data leaves the hub.
     */
    fun fetchPgsScore(context: Context, pgsId: String): Result<String> {
        val normalized = normalizePgsId(pgsId)
            ?: return Result.failure(IllegalStateException("invalid PGS ID; expected format like PGS000018"))
        val baseUrl = normalizeAndValidateHubUrl(ManziSync.serverUrl(context))
            ?: return Result.failure(IllegalStateException("invalid Manzi hub URL; check Sync settings"))

        val payloadBytes = DnaJson
            .encodeToString(DnaFetchPgsRequest.serializer(), DnaFetchPgsRequest(normalized))
            .toByteArray(Charsets.UTF_8)

        var conn: HttpURLConnection? = null
        return try {
            conn = openConnection(
                context = context,
                url = "$baseUrl/api/dna/fetch",
                method = "POST",
                readTimeoutMs = PGS_FETCH_TIMEOUT_MS,
            ).apply {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                setFixedLengthStreamingMode(payloadBytes.size)
            }
            conn.outputStream.use { out ->
                out.write(payloadBytes)
                out.flush()
            }

            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                return Result.failure(IllegalStateException(AUTH_REJECTED_ERROR))
            }
            val body = readBodyUtf8(conn, MAX_SMALL_JSON_BYTES)
            val parsed = runCatching { parseFetchPgsResponse(body) }.getOrNull()
            val succeeded = parsed != null &&
                parsed.error.isNullOrBlank() &&
                (parsed.ok == true || (parsed.ok == null && !parsed.file.isNullOrBlank()))
            if (code !in 200..299 || !succeeded) {
                val detail = parsed?.error?.takeIf { it.isNotBlank() }
                    ?: parsed?.message?.takeIf { it.isNotBlank() }
                    ?: "HTTP $code"
                return Result.failure(IllegalStateException("failed to add $normalized: $detail"))
            }
            Diagnostics.log(TAG, "fetched public PGS catalog score $normalized")
            val status = parsed.file?.takeIf { it.isNotBlank() }
                ?.let { "Added $normalized ($it)" }
                ?: "Added $normalized"
            Result.success(status)
        } catch (t: Throwable) {
            Diagnostics.log(TAG, "PGS fetch failed: ${t.javaClass.simpleName}")
            Result.failure(
                IllegalStateException("PGS fetch failed: ${t.message ?: t.javaClass.simpleName}", t)
            )
        } finally {
            conn?.disconnect()
        }
    }

    // ── Internal helpers ──────────────────────────────────────────────────────

    private fun openConnection(
        context: Context,
        url: String,
        method: String,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            instanceFollowRedirects = false
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = readTimeoutMs
            useCaches = false
            setRequestProperty(DASH_HEADER_NAME, DASH_HEADER_VALUE)
            setRequestProperty("Accept", "application/json")
            ManziSync.authHeader(context)?.let { setRequestProperty("Authorization", it) }
        }

    private fun readBodyUtf8(conn: HttpURLConnection, maxBytes: Int): String {
        val stream = try {
            if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
        } catch (_: Exception) {
            conn.errorStream
        } ?: return ""
        return stream.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8 * 1024)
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

    private fun findMatchedGenotype(traits: List<DnaTraitResult>, rsid: String): String? =
        traits.firstOrNull {
            it.found && !it.noCall && it.rsid.trim().equals(rsid, ignoreCase = true)
        }?.genotype

    private val DIPLOID_GENOTYPE_REGEX =
        Regex("^\\s*([ACGT])\\s*[/|\\s]?\\s*([ACGT])\\s*$", RegexOption.IGNORE_CASE)

    private fun normalizeDiploid(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val match = DIPLOID_GENOTYPE_REGEX.matchEntire(raw) ?: return null
        val a = match.groupValues[1].uppercase(Locale.US)[0]
        val b = match.groupValues[2].uppercase(Locale.US)[0]
        return if (a <= b) "$a$b" else "$b$a"
    }

    private fun encodeQueryValue(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}

// Top-level convenience delegates for direct imports and pure JVM tests.
fun deriveInsights(report: DnaReport): DnaInsights = DnaRepository.deriveInsights(report)
fun deriveApoe(rs429358: String?, rs7412: String?): ApoeSynthesis? =
    DnaRepository.deriveApoe(rs429358, rs7412)
fun deriveMthfr(rs1801133: String?, rs1801131: String?): MthfrSynthesis? =
    DnaRepository.deriveMthfr(rs1801133, rs1801131)
fun isValidPgsId(raw: String): Boolean = DnaRepository.isValidPgsId(raw)
fun normalizePgsId(raw: String): String? = DnaRepository.normalizePgsId(raw)
