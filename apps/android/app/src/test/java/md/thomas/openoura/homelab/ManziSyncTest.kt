package md.thomas.openoura.homelab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for [ManziSync] Basic Auth header encoding, URL validation,
 * SQLite header validation, and hub JSON payload parsing.
 */
class ManziSyncTest {

    @Test
    fun `buildBasicAuthHeader matches RFC 7617 test vector`() {
        assertEquals(
            "Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==",
            buildBasicAuthHeader("Aladdin", "open sesame"),
        )
        assertEquals(
            "Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==",
            ManziSync.buildBasicAuthHeader("Aladdin", "open sesame"),
        )
    }

    @Test
    fun `buildBasicAuthHeader trims username whitespace without trimming password spaces`() {
        assertEquals(
            "Basic QWxhZGRpbjpvcGVuIHNlc2FtZQ==",
            buildBasicAuthHeader("  Aladdin \t ", "open sesame"),
        )
        assertEquals(
            "Basic QWxhZGRpbjogb3BlbiBzZXNhbWUg",
            buildBasicAuthHeader("  Aladdin  ", " open sesame "),
        )
        assertEquals(
            "Basic QWxhZGRpbjog",
            buildBasicAuthHeader("Aladdin", " "),
        )
    }

    @Test
    fun `buildBasicAuthHeader returns null on blank username or empty password`() {
        assertNull(buildBasicAuthHeader("", "open sesame"))
        assertNull(buildBasicAuthHeader("   ", "open sesame"))
        assertNull(buildBasicAuthHeader("\t\n", "open sesame"))
        assertNull(buildBasicAuthHeader("Aladdin", ""))
        assertNull(buildBasicAuthHeader("", ""))
        assertNull(buildBasicAuthHeader("   ", ""))
    }

    @Test
    fun `normalizeAndValidateHubUrl accepts https and local or tailscale http`() {
        assertEquals(
            "https://oura.pakbania.nyc",
            normalizeAndValidateHubUrl("https://oura.pakbania.nyc/"),
        )
        assertEquals(
            "https://oura.pakbania.nyc",
            normalizeAndValidateHubUrl("  https://OURA.PAKBANIA.NYC///  "),
        )
        assertEquals(
            "https://oura.pakbania.nyc:8443/hub",
            normalizeAndValidateHubUrl("https://oura.pakbania.nyc:8443/hub/"),
        )
        assertEquals(
            "http://100.84.127.45:8090",
            normalizeAndValidateHubUrl("http://100.84.127.45:8090"),
        )
        assertEquals(
            "http://100.64.0.1:8090",
            normalizeAndValidateHubUrl("http://100.64.0.1:8090/"),
        )
        assertEquals(
            "http://100.127.255.254:8090",
            normalizeAndValidateHubUrl("http://100.127.255.254:8090"),
        )
        assertEquals(
            "http://127.0.0.1:8090",
            normalizeAndValidateHubUrl("http://127.0.0.1:8090"),
        )
        assertEquals(
            "http://localhost:8090",
            normalizeAndValidateHubUrl("http://localhost:8090/"),
        )
        assertEquals(
            "http://192.168.1.42:8090",
            normalizeAndValidateHubUrl("http://192.168.1.42:8090/"),
        )
    }

    @Test
    fun `normalizeAndValidateHubUrl rejects cleartext internet, non-http schemes, and malformed urls`() {
        assertNull(normalizeAndValidateHubUrl("http://example.com"))
        assertNull(normalizeAndValidateHubUrl("http://oura.pakbania.nyc"))
        assertNull(normalizeAndValidateHubUrl("http://8.8.8.8:8090"))
        // Outside RFC 6598 CGNAT 100.64.0.0/10
        assertNull(normalizeAndValidateHubUrl("http://100.63.255.254:8090"))
        assertNull(normalizeAndValidateHubUrl("http://100.128.0.1:8090"))
        assertNull(normalizeAndValidateHubUrl("ftp://oura.pakbania.nyc"))
        assertNull(normalizeAndValidateHubUrl("file:///tmp/oura.db"))
        assertNull(normalizeAndValidateHubUrl(""))
        assertNull(normalizeAndValidateHubUrl("   "))
        assertNull(normalizeAndValidateHubUrl("not a url"))
        assertNull(normalizeAndValidateHubUrl("https://"))
        assertNull(normalizeAndValidateHubUrl("https://user:pass@oura.pakbania.nyc"))
        assertNull(normalizeAndValidateHubUrl("https://oura.pakbania.nyc?token=1"))
        assertNull(normalizeAndValidateHubUrl("https://oura.pakbania.nyc#section"))
        assertNull(normalizeAndValidateHubUrl("http://127.0.0.1:99999"))
    }

    @Test
    fun `isValidSqliteHeader validates magic prefix and minimum 100-byte length`() {
        val magic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

        val exactMin = ByteArray(100)
        magic.copyInto(exactMin)
        assertTrue(isValidSqliteHeader(exactMin))

        val fullPage = ByteArray(4096)
        magic.copyInto(fullPage)
        assertTrue(isValidSqliteHeader(fullPage))

        // Too short even with valid magic
        val shortBuf = ByteArray(99)
        magic.copyInto(shortBuf)
        assertFalse(isValidSqliteHeader(shortBuf))
        assertFalse(isValidSqliteHeader(ByteArray(0)))

        // Wrong magic (e.g. HTML error response >= 100 bytes)
        val html = ("<html><body>502 Bad Gateway</body></html>" + " ".repeat(100))
            .toByteArray(Charsets.US_ASCII)
        assertFalse(isValidSqliteHeader(html))

        // Corrupted NUL terminator at byte 15
        val badTerminator = exactMin.copyOf()
        badTerminator[15] = 'X'.code.toByte()
        assertFalse(isValidSqliteHeader(badTerminator))
    }

    @Test
    fun `parseRingKeyResponse accepts valid 32-hex payloads and rejects invalid ones`() {
        val syntheticLower = "a1".repeat(16)
        val syntheticUpper = "B2".repeat(16)

        assertEquals(syntheticLower, parseRingKeyResponse("""{"key":"$syntheticLower"}"""))
        assertEquals(syntheticUpper, parseRingKeyResponse("""{"ok":true,"key":"  $syntheticUpper  "}"""))

        assertNull(parseRingKeyResponse("""{"ok":false,"key":"$syntheticLower"}"""))
        assertNull(parseRingKeyResponse("""{"key":"a1b2c3d4"}"""))
        assertNull(parseRingKeyResponse("""{"key":"${syntheticLower}00"}"""))
        assertNull(parseRingKeyResponse("""{"key":"${"z".repeat(32)}"}"""))
        assertNull(parseRingKeyResponse("""{"ok":true}"""))
        assertNull(parseRingKeyResponse("""{}"""))
        assertNull(parseRingKeyResponse("not-json"))
        assertNull(parseRingKeyResponse(""))
    }

    @Test
    fun `parseHubImportResponse parses ok, error, message, and malformed payloads`() {
        val ok = parseHubImportResponse("""{"ok":true,"bytes":2457600,"events":18432,"extra":"ignored"}""")
        assertTrue(ok.ok)
        assertEquals(2457600L, ok.bytes)
        assertEquals(18432L, ok.events)
        assertNull(ok.error)

        val err = parseHubImportResponse("""{"ok":false,"error":"corrupt sqlite header"}""")
        assertFalse(err.ok)
        assertEquals(0L, err.bytes)
        assertNull(err.events)
        assertEquals("corrupt sqlite header", err.error)

        val msgErr = parseHubImportResponse("""{"ok":false,"message":"missing header"}""")
        assertFalse(msgErr.ok)
        assertEquals("missing header", msgErr.error)

        val malformed = parseHubImportResponse("<html>502</html>")
        assertFalse(malformed.ok)
        assertNotNull(malformed.error)
    }

    @Test
    fun `AppUpdater parses remote version metadata and detects newer versionCode`() {
        val sha = "a".repeat(64)
        val parsed = AppUpdater.parseRemoteVersion(
            """{"versionName":"0.1.1-lite","versionCode":2,"sha256":"$sha","sizeBytes":29161824,"builtAtUtc":"2026-12-17T23:00:00Z"}"""
        )
        assertEquals("0.1.1-lite", parsed.versionName)
        assertEquals(2L, parsed.versionCode)
        assertEquals(sha, parsed.sha256)

        assertTrue(AppUpdateCheck("0.1.0-lite", 1L, parsed).updateAvailable)
        assertFalse(AppUpdateCheck("0.1.1-lite", 2L, parsed).updateAvailable)
        assertFalse(AppUpdateCheck("0.2.0-lite", 3L, parsed).updateAvailable)
    }

    @Test
    fun `isValidPdfHeader validates magic prefix and minimum size`() {
        val pdfBytes = ("%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF").toByteArray(Charsets.US_ASCII)
        assertTrue(isValidPdfHeader(pdfBytes))
        assertFalse(isValidPdfHeader("%PDF-1.7".toByteArray(Charsets.US_ASCII)))
        val htmlBytes = ("<!DOCTYPE html><html><body>Paywall abstract page content</body></html>").toByteArray(Charsets.US_ASCII)
        assertFalse(isValidPdfHeader(htmlBytes))
    }

    @Test
    fun `parsePapersIndex handles array, nested papers list, and keyed map payloads`() {
        val arrayPayload = """
            [
              {"key":"Plews 2013","status":"open_pdf","filename":"plews_2013.pdf","path":"/api/papers/plews_2013.pdf"},
              {"key":"Ainsworth 2011","status":"pubmed_abstract_only"}
            ]
        """.trimIndent()
        val parsedArray = parsePapersIndex(arrayPayload)
        assertEquals(2, parsedArray.size)
        val plews = parsedArray[ManziSync.normalizePaperKey("  plews  2013 ")]
        assertNotNull(plews)
        assertTrue(plews!!.isOpenPdf)
        assertEquals("plews_2013.pdf", plews.filename)
        val ainsworth = parsedArray[ManziSync.normalizePaperKey("Ainsworth 2011")]
        assertNotNull(ainsworth)
        assertTrue(ainsworth!!.isPubmedAbstractOnly)
        assertFalse(ainsworth.isOpenPdf)

        val mapPayload = """
            {
              "ok": true,
              "papers": {
                "Buchheit 2014": {"status":"open_pdf","filename":"../../buchheit_2014.pdf"}
              }
            }
        """.trimIndent()
        val parsedMap = parsePapersIndex(mapPayload)
        val buchheit = parsedMap[ManziSync.normalizePaperKey("Buchheit 2014")]
        assertNotNull(buchheit)
        assertTrue(buchheit!!.isOpenPdf)
        assertEquals("buchheit_2014.pdf", buchheit.filename)

        assertTrue(parsePapersIndex("not-json").isEmpty())
        assertTrue(parsePapersIndex("").isEmpty())
    }
}
