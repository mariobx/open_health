package md.thomas.openoura.cards.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CitationRegistryTest {

    @Test
    fun registryContainsAll138UniqueStudiesWithValidHttpsUrls() {
        assertEquals(138, CitationRegistry.all.size)
        val keys = CitationRegistry.all.map { it.key }
        assertEquals(keys.size, keys.distinct().size)

        val forbiddenTempSubstrings = listOf(
            "exlibrisgroup.com",
            "X-Amz-Signature",
            "Signature=",
            "Expires=",
            "token=",
            "session=",
        )
        for (ref in CitationRegistry.all) {
            assertTrue("Blank title for ${ref.key}", ref.title.isNotBlank())
            assertTrue("Non-HTTPS url for ${ref.key}: ${ref.url}", ref.url.startsWith("https://"))
            for (bad in forbiddenTempSubstrings) {
                assertFalse("Temporary/signed URL forbidden for ${ref.key}: ${ref.url}", ref.url.contains(bad))
            }
            ref.wikiUrl?.let { wiki ->
                assertTrue("Invalid wikiUrl for ${ref.key}: $wiki", wiki.startsWith("https://en.wikipedia.org/wiki/"))
            }
        }
    }

    @Test
    fun eachSourceKindMatchesItsHonestDestinationUrlContract() {
        for (ref in CitationRegistry.all) {
            when (ref.kind) {
                CitationSourceKind.PDF -> {
                    val lower = ref.url.lowercase()
                    val looksLikeDirectPdf = lower.endsWith(".pdf") ||
                        lower.endsWith("/pdf") ||
                        lower.contains("/pdf/") ||
                        lower.contains("type=printable") ||
                        lower.contains("articles.adsabs.harvard.edu/pdf/")
                    assertTrue("PDF kind must point to direct PDF for ${ref.key}: ${ref.url}", looksLikeDirectPdf)
                    assertFalse("PDF kind must not be a PMC HTML/WAF path: ${ref.url}", lower.contains("pmc.ncbi.nlm.nih.gov"))
                }
                CitationSourceKind.ARXIV -> {
                    assertTrue("ARXIV kind must point to arxiv.org/pdf/: ${ref.url}", ref.url.startsWith("https://arxiv.org/pdf/"))
                }
                CitationSourceKind.PMC -> {
                    assertTrue("PMC kind must point to pmc.ncbi.nlm.nih.gov/articles/PMC: ${ref.url}", ref.url.startsWith("https://pmc.ncbi.nlm.nih.gov/articles/PMC"))
                }
                CitationSourceKind.WIKIPEDIA -> {
                    assertTrue("WIKIPEDIA kind must point to en.wikipedia.org/wiki/: ${ref.url}", ref.url.startsWith("https://en.wikipedia.org/wiki/"))
                }
                CitationSourceKind.PUBMED -> {
                    assertTrue("PUBMED kind must point to pubmed.ncbi.nlm.nih.gov/: ${ref.url}", ref.url.startsWith("https://pubmed.ncbi.nlm.nih.gov/"))
                }
            }
        }
    }

    @Test
    fun allCompoundAndSingleCitationsUsedAcrossTheAppResolveWithZeroUnmappedTokens() {
        val appCitationStrings = listOf(
            "Ainsworth 2011",
            "Arterial Stiffness Collab 2010",
            "Banister 1975 / Allen & Coggan 2006",
            "Baron 2013; Lambiase 2013",
            "Batschelet 1981 · Refinetti 2007",
            "Bauer 2006",
            "Benjamini & Hochberg 1995",
            "Bennet 2007 · Clarke 2009 · Helgadottir 2007",
            "Berry 2012 · Chung 2012",
            "Boer 1984 · Watson 1980 · Deurenberg 1991",
            "Bourdon 2017 / Meeusen 2013",
            "Box 1970; Kline 2014",
            "Brage 2004; Fisher 1921",
            "Buchheit 2014",
            "Bull 2020 · IPAQ 2003",
            "CPIC (Lee 2022, Johnson 2017)",
            "Carlsson 2009 · Silva 2020 · WTCCC 2007",
            "Carskadon 2011",
            "Choi 2011 · Migueles 2017",
            "Cornelissen 2014 · Monk 2005",
            "FAO/WHO/UNU 2004",
            "Fischer 2021",
            "Fisher 1921; Plews 2013",
            "Foster 1998",
            "Gabbett 2016",
            "Gabbett 2016 / Williams 2017",
            "Gries & Brooks 1996",
            "Hedges 1981; Efron 1993",
            "Hirshkowitz 2015",
            "IEEE 1139",
            "Jones et al. 2019 · Lane et al. 2016",
            "Kaminsky 2015",
            "Karjalainen 1986",
            "Kim 2003 · Yoshiura 2006 · Eiberg 2008",
            "Kistler 1998; Fisher 1921",
            "Kitamura 2016",
            "Kiviniemi 2007",
            "Kiviniemi 2007 / Plews 2013",
            "Kline 2014; Fisher 1921",
            "Kräuchi 2007",
            "Lambert et al. 2021",
            "Liew 2015 · Jiang 2018 · Feder 1996",
            "Lomb 1976 · Task Force 1996",
            "Lovato 2010",
            "Ma et al. 2013",
            "Maijala 2019 · Mason 2022",
            "Mason 2022",
            "Meyer-Lindenberg 2006 · Egan 2003 · Hariri 2009",
            "Mifflin-St Jeor 1990 · Mosteller 1987",
            "Miller 2020 · Natarajan 2021",
            "Mishra 2020 · Radin 2020",
            "Natarajan 2021 · Chourpiliadis 2023",
            "O'Brien 1988 · Ben-Dov 2007",
            "Ohayon 2004",
            "Ohayon 2017",
            "Orphanidou 2015 · Lipponen 2019",
            "Ostchega 2011",
            "Peng 1995 · Gronwald 2020",
            "Phillips 2017",
            "Plett 2015",
            "Plews 2012 / Flatt & Esco 2016",
            "Plews 2013",
            "Plews 2013 / Buchheit 2014",
            "Refinetti 2007",
            "Refinetti 2007 · Bowman 2021",
            "Roenneberg 2012",
            "Roenneberg 2012 · Refinetti 2007",
            "Rowlands 2019",
            "SNPedia / ClinVar",
            "Sherry et al. 2001",
            "Spearman 1904",
            "Stamatakis 2022",
            "Stanley 2013",
            "Swihart 2008",
            "Tanaka 2001",
            "Tanaka 2001 · Karvonen 1957",
            "Task Force 1996",
            "Task Force 1996 · Baevsky 2009",
            "Tremblay 2017 · Diaz 2017",
            "Trinder 2001 · Boudreau 2013",
            "Troiano 2008 · Migueles 2017",
            "Tudor-Locke 2011",
            "Van Someren 1999",
            "Van Someren 1999 · Witting 1990",
            "WHO 2000 · Devine 1974",
            "Watson 2015",
            "Watson 2015; Hedges 1981; Efron 1993",
            "Werner 2015; Fisher 1921",
            "Wittmann 2006 · Jankowski 2017",
            // New visual widgets (1-8 from B3 + 9-14 from B4)
            "Plews 2013 · Kellmann 2018",
            "Verkuil 2016 · Kistler 1998 · Shaffer & Ginsberg 2017",
            "Impellizzeri 2019 · Gabbett 2016 · Bourdon 2017",
            "Feng 2023 · Bowman 2021 · Van Someren 1999",
            "Windred 2024 · Phillips 2017",
            "Dijk 2009 · Ohayon 2004 · Carskadon 2011",
            "Bianchi 2010 · Swihart 2008",
            "Sadeh 2011 · Cole 1992",
            "Shaffer & Ginsberg 2017 · Herzig 2018",
            "Boudreau 2013 · Herzig 2018 · Trinder 2001",
            "Coyle & González-Alonso 2001 · Spathis 2022",
            "Spathis 2022 · Gonzales 2023 · Coyle & González-Alonso 2001",
            "Saint-Maurice 2020 · Tudor-Locke 2011",
            "Saint-Maurice 2020 · Rowlands 2019 · Bull 2020",
            "Kräuchi 2007 · Harding 2019",
            "Lavie 1986 · Nikbakhtian 2021",
            "Nikbakhtian 2021 · Lavie 1986 · Werner 2015",
            "Jones et al. 2019 · Dashti 2019 · Gonzales 2023 · Feng 2023",
            "Jones et al. 2019 · Dashti 2019 · Ma et al. 2013 · Meyer-Lindenberg 2006",
        )
        for (raw in appCitationStrings) {
            val unresolved = CitationRegistry.unresolvedTokens(raw)
            assertTrue("Unresolved tokens in '$raw': $unresolved", unresolved.isEmpty())
            val resolved = CitationRegistry.resolveAll(raw)
            assertTrue("Expected >= 1 resolved CitationRef for '$raw'", resolved.isNotEmpty())
        }
    }

    @Test
    fun nonStudyTagsReturnEmptyAndDoNotReportUnresolved() {
        assertTrue(CitationRegistry.isNonStudyTag("Ring Telemetry"))
        assertTrue(CitationRegistry.isNonStudyTag(null))
        assertTrue(CitationRegistry.isNonStudyTag("   "))
        assertTrue(CitationRegistry.resolveAll("Ring Telemetry").isEmpty())
        assertTrue(CitationRegistry.unresolvedTokens("Ring Telemetry").isEmpty())
    }

    @Test
    fun diacriticsAndAliasesResolveCleanly() {
        val krauchi = CitationRegistry.lookup("Krauchi 2007")
        assertNotNull(krauchi)
        assertEquals("Kräuchi 2007", krauchi!!.key)

        val cpic = CitationRegistry.resolveAll("CPIC (Lee 2022, Johnson 2017)")
        assertEquals(listOf("Lee 2022", "Johnson 2017"), cpic.map { it.key })

        val fao = CitationRegistry.resolveAll("FAO/WHO/UNU 2004")
        assertEquals(1, fao.size)
        assertEquals(CitationSourceKind.PDF, fao.first().kind)

        val coyleAscii = CitationRegistry.lookup("Coyle & Gonzalez-Alonso 2001")
        assertNotNull(coyleAscii)
        assertEquals("Coyle & González-Alonso 2001", coyleAscii!!.key)

        val coyleShort = CitationRegistry.lookup("coyle 2001")
        assertNotNull(coyleShort)
        assertEquals("Coyle & González-Alonso 2001", coyleShort!!.key)

        val shafferShort = CitationRegistry.lookup("shaffer 2017")
        assertNotNull(shafferShort)
        assertEquals("Shaffer & Ginsberg 2017", shafferShort!!.key)
    }

    @Test
    fun openAccessDirectPdfCoverageIncludesKeyModernStudies() {
        val directPdfKeys = listOf(
            "Mason 2022",
            "Phillips 2017",
            "Buchheit 2014",
            "Gronwald 2020",
            "Natarajan 2021",
            "Mishra 2020",
            "Stamatakis 2022",
            "Ostchega 2011",
            "Benjamini & Hochberg 1995",
            "Lomb 1976",
            "Bianchi 2010",
            "Dashti 2019",
            "Feng 2023",
            "Gonzales 2023",
            "Harding 2019",
            "Herzig 2018",
            "Shaffer & Ginsberg 2017",
            "Spathis 2022",
        )
        for (k in directPdfKeys) {
            val ref = CitationRegistry.lookup(k)
            assertNotNull("Missing $k", ref)
            assertEquals("Expected direct PDF for $k", CitationSourceKind.PDF, ref!!.kind)
        }
    }
}
