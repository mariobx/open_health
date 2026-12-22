package md.thomas.openoura.cards.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import md.thomas.openoura.cards.dashboard.DashboardWidgetCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Locale

class WidgetCatalogExportTest {

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    @Test
    fun all142WidgetsHaveCompletePlainEnglishMetadataAndExportCatalogJson() {
        val specs = DashboardWidgetCatalog.all
        assertEquals("Expected 142 registered Dashboard widgets", 142, specs.size)

        val allMeta = WidgetGuideRegistry.allMetadata()
        assertEquals("Batch A + Batch B + Batch C must cover all 142 widgets without overlap", 142, allMeta.size)

        // Optional papers index lookup if staged index.json exists on disk.
        val papersByKey = loadPapersByCitationKey()
        val repoDocsDir = locateRepoDocsDir()
        val existingPapersByWidgetId = loadExistingOpencloudPapers(
            repoDocsDir?.let { File(it, "widgets_catalog.json") },
        )
        var widgetsWithPapers = 0

        val widgetsJson = buildJsonArray {
            for (spec in specs) {
                val meta = allMeta[spec.id]
                assertNotNull("Missing WidgetPlainMetadata for ${spec.id}", meta)
                meta!!

                assertEquals(spec.id, meta.widgetId)
                assertTrue("${spec.id} plainSubtitle blank", meta.plainSubtitle.isNotBlank())
                assertTrue("${spec.id} whatItMeans blank", meta.whatItMeans.isNotBlank())
                assertTrue("${spec.id} whatMovesIt blank", meta.whatMovesIt.isNotBlank())
                assertTrue("${spec.id} formulaSummary blank", meta.formulaSummary.isNotBlank())

                for ((fieldName, text) in listOf(
                    "plainSubtitle" to meta.plainSubtitle,
                    "whatItMeans" to meta.whatItMeans,
                    "whatMovesIt" to meta.whatMovesIt,
                    "formulaSummary" to meta.formulaSummary,
                    "trustNote" to (meta.trustNote ?: ""),
                )) {
                    assertFalse("${spec.id} $fieldName contains em dash", text.contains('\u2014'))
                    assertFalse("${spec.id} $fieldName contains en dash", text.contains('\u2013'))
                    assertFalse("${spec.id} $fieldName contains double hyphen", text.contains("--"))
                }

                for (ck in meta.citationKeys) {
                    assertNotNull(
                        "${spec.id} references unresolved CitationRegistry key '$ck'",
                        CitationRegistry.lookup(ck),
                    )
                }

                val opencloudPapers = if (papersByKey.isNotEmpty()) {
                    meta.citationKeys.mapNotNull { ck ->
                        papersByKey[ck.lowercase(Locale.US)]
                    }.distinct()
                } else {
                    existingPapersByWidgetId[spec.id].orEmpty()
                }
                if (opencloudPapers.isNotEmpty()) {
                    widgetsWithPapers += 1
                }

                val domainLabel = spec.domain?.name?.lowercase(Locale.US)
                    ?: spec.group.name.lowercase(Locale.US)

                add(
                    buildJsonObject {
                        put("id", spec.id)
                        put("title", spec.title)
                        put("domain", domainLabel)
                        put("group", spec.group.label)
                        put("dayOneLive", spec.dayOneLive)
                        put("plainSubtitle", meta.plainSubtitle)
                        put("whatItMeans", meta.whatItMeans)
                        put("whatMovesIt", meta.whatMovesIt)
                        put("trustLevel", meta.trustLevel.id)
                        put("trustBadge", meta.trustLevel.badgeLabel)
                        if (!meta.trustNote.isNullOrBlank()) {
                            put("trustNote", meta.trustNote)
                        }
                        put("formulaSummary", meta.formulaSummary)
                        put(
                            "summaryPaths",
                            buildJsonArray {
                                for (p in meta.summaryPaths) add(kotlinx.serialization.json.JsonPrimitive(p))
                            },
                        )
                        put(
                            "citationKeys",
                            buildJsonArray {
                                for (ck in meta.citationKeys) add(kotlinx.serialization.json.JsonPrimitive(ck))
                            },
                        )
                        put(
                            "opencloudPapers",
                            buildJsonArray {
                                for (op in opencloudPapers) add(kotlinx.serialization.json.JsonPrimitive(op))
                            },
                        )
                    },
                )
            }
        }

        val rootObj = buildJsonObject {
            put("schemaVersion", 1)
            put("widgetCount", specs.size)
            put("widgets", widgetsJson)
        }

        if (papersByKey.isNotEmpty() || existingPapersByWidgetId.values.any { it.isNotEmpty() }) {
            assertTrue(
                "Expected exported catalog to preserve opencloudPapers links when available",
                widgetsWithPapers > 0,
            )
        }

        if (repoDocsDir != null) {
            val outFile = File(repoDocsDir, "widgets_catalog.json")
            outFile.writeText(prettyJson.encodeToString(JsonObject.serializer(), rootObj) + "\n", Charsets.UTF_8)
            assertTrue("Expected widgets_catalog.json to be written", outFile.isFile && outFile.length() > 10_000L)
        }
    }

    private fun loadExistingOpencloudPapers(catalogFile: File?): Map<String, List<String>> {
        if (catalogFile == null || !catalogFile.isFile) return emptyMap()
        return runCatching {
            val parsed = Json.parseToJsonElement(catalogFile.readText(Charsets.UTF_8)).jsonObject
            val arr = parsed["widgets"]?.jsonArray ?: return emptyMap()
            buildMap {
                for (el in arr) {
                    val obj = el.jsonObject
                    val id = obj["id"]?.jsonPrimitive?.content ?: continue
                    val papers = obj["opencloudPapers"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }
                        .orEmpty()
                    if (papers.isNotEmpty()) {
                        put(id, papers)
                    }
                }
            }
        }.getOrElse { emptyMap() }
    }

    private fun locateRepoDocsDir(): File? {
        var cur: File? = File(System.getProperty("user.dir") ?: return null).absoluteFile
        repeat(6) {
            val d = cur ?: return null
            val docs = File(d, "docs")
            val cargo = File(d, "Cargo.toml")
            if (docs.isDirectory && cargo.isFile) return docs
            cur = d.parentFile
        }
        return null
    }

    private fun loadPapersByCitationKey(): Map<String, String> {
        val candidates = listOfNotNull(
            System.getenv("OPENHEALTH_PAPERS_INDEX")?.let(::File),
            File("/home/mario/.gemini/antigravity-cli/brain/4d21bfee-ded5-46ba-b55f-bdd5e5fb826a/scratch/papers/pdfs/index.json"),
            locateRepoDocsDir()?.let { File(it, "papers_index.json") },
        )
        val indexFile = candidates.firstOrNull { it.isFile } ?: return emptyMap()
        return runCatching {
            val parsed = Json.parseToJsonElement(indexFile.readText(Charsets.UTF_8)).jsonObject
            val arr = parsed["papers"]?.jsonArray ?: return emptyMap()
            buildMap {
                for (el in arr) {
                    val obj = el.jsonObject
                    val key = obj["key"]?.jsonPrimitive?.content ?: continue
                    val ocPath = obj["opencloud_path"]?.jsonPrimitive?.content
                        ?.takeIf { it.isNotBlank() && it != "null" }
                        ?: obj["filename"]?.jsonPrimitive?.content
                            ?.takeIf { it.isNotBlank() && it != "null" }
                            ?.let { "Documents/OpenHealth-Papers/$it" }
                        ?: continue
                    put(key.lowercase(Locale.US), ocPath)
                }
            }
        }.getOrElse { emptyMap() }
    }
}
