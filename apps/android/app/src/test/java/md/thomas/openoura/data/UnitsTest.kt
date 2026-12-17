package md.thomas.openoura.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verifies US Imperial conversions and display formatters in [Units] alongside the
 * SI-storage / Imperial-display boundary on [VitalKind.TEMP].
 */
class UnitsTest {

    @Test
    fun `cToF converts Celsius reference points accurately`() {
        assertEquals(32.0, Units.cToF(0.0), 1e-9)
        assertEquals(98.6, Units.cToF(37.0), 1e-9)
        assertEquals(97.7, Units.cToF(36.5), 1e-9)
        assertEquals(-40.0, Units.cToF(-40.0), 1e-9)
        assertEquals(212.0, Units.cToF(100.0), 1e-9)
    }

    @Test
    fun `deltaCToF scales temperature deviations without adding 32`() {
        assertEquals(0.0, Units.deltaCToF(0.0), 1e-9)
        assertEquals(0.9, Units.deltaCToF(0.5), 1e-9)
        assertEquals(-1.8, Units.deltaCToF(-1.0), 1e-9)
        assertEquals(1.8, Units.deltaCToF(1.0), 1e-9)
    }

    @Test
    fun `mToMiles converts metres to statute miles`() {
        assertEquals(0.0, Units.mToMiles(0.0), 1e-9)
        assertEquals(1.0, Units.mToMiles(1609.344), 1e-9)
        assertEquals(5.0, Units.mToMiles(8046.72), 1e-9)
    }

    @Test
    fun `kgToLbs and lbsToKg round-trip cleanly`() {
        assertEquals(0.0, Units.kgToLbs(0.0), 1e-9)
        assertEquals(0.0, Units.lbsToKg(0.0), 1e-9)
        assertEquals(2.20462262185, Units.kgToLbs(1.0), 1e-9)
        assertEquals(165.3467, Units.kgToLbs(75.0), 1e-3)

        for (kg in listOf(45.0, 62.5, 75.0, 90.3, 120.0)) {
            assertEquals(kg, Units.lbsToKg(Units.kgToLbs(kg)), 1e-9)
        }
        for (lbs in listOf(100.0, 145.5, 165.0, 210.0)) {
            assertEquals(lbs, Units.kgToLbs(Units.lbsToKg(lbs)), 1e-9)
        }
    }

    @Test
    fun `mToFeetInches and ftInToMeters round-trip and carry 12-inch rollover`() {
        assertEquals(6 to 0, Units.mToFeetInches(1.8288))
        // 71.6 inches rounds to 72 inches -> carries over to 6 ft 0 in instead of 5 ft 12 in
        assertEquals(6 to 0, Units.mToFeetInches(71.6 * 0.0254))
        assertEquals(5 to 10, Units.mToFeetInches(1.78))
        assertEquals(1.8288, Units.ftInToMeters(6, 0), 1e-9)
        assertEquals(1.778, Units.ftInToMeters(5, 10), 1e-9)

        for (ft in 4..7) {
            for (inch in 0..11) {
                assertEquals(ft to inch, Units.mToFeetInches(Units.ftInToMeters(ft, inch)))
            }
        }

        assertEquals(0 to 0, Units.mToFeetInches(0.0))
        assertEquals(0 to 0, Units.mToFeetInches(-1.8))
        assertEquals(0.0, Units.ftInToMeters(-2, -3), 1e-9)
    }

    @Test
    fun `fmtTempF and fmtTempFNumber format Fahrenheit temperatures`() {
        assertEquals("32.0°F", Units.fmtTempF(0.0))
        assertEquals("97.7°F", Units.fmtTempF(36.5))
        assertEquals("98.6°F", Units.fmtTempF(37.0))
        assertEquals("98.60°F", Units.fmtTempF(37.0, decimals = 2))

        assertEquals("97.7", Units.fmtTempFNumber(36.5))
        assertEquals("98.60", Units.fmtTempFNumber(37.0, decimals = 2))
    }

    @Test
    fun `fmtDeltaTempF formats signed Fahrenheit deviations`() {
        assertEquals("+0.9°F", Units.fmtDeltaTempF(0.5))
        assertEquals("-1.8°F", Units.fmtDeltaTempF(-1.0))
        assertEquals("+0.0°F", Units.fmtDeltaTempF(0.0))
        assertEquals("-0.4°F", Units.fmtDeltaTempF(-0.2))
        assertEquals("+0.90°F", Units.fmtDeltaTempF(0.5, decimals = 2))
    }

    @Test
    fun `fmtMiles formats metres as statute miles`() {
        assertEquals("0.0 mi", Units.fmtMiles(0.0))
        assertEquals("1.0 mi", Units.fmtMiles(1609.344))
        assertEquals("3.8 mi", Units.fmtMiles(6180.0))
    }

    @Test
    fun `fmtCal formats rounded US calories`() {
        assertEquals("0 cal", Units.fmtCal(0.0))
        assertEquals("412 cal", Units.fmtCal(412.4))
        assertEquals("413 cal", Units.fmtCal(412.6))
    }

    @Test
    fun `fmtDurationSeconds formats seconds, minutes, hours, and negatives`() {
        assertEquals("0s", Units.fmtDurationSeconds(0.0))
        assertEquals("45s", Units.fmtDurationSeconds(45.0))
        assertEquals("1m", Units.fmtDurationSeconds(60.0))
        assertEquals("2m", Units.fmtDurationSeconds(150.0))
        assertEquals("1h 00m", Units.fmtDurationSeconds(3600.0))
        assertEquals("1h 05m", Units.fmtDurationSeconds(3900.0))
        assertEquals("-2m", Units.fmtDurationSeconds(-125.0))
        assertEquals("-1h 01m", Units.fmtDurationSeconds(-3660.0))
    }

    @Test
    fun `formatters and height helper handle null, NaN, and Infinity safely`() {
        val invalid = listOf<Double?>(
            null,
            Double.NaN,
            Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY,
        )
        for (v in invalid) {
            assertEquals("—", Units.fmtTempFNumber(v))
            assertEquals("—", Units.fmtTempF(v))
            assertEquals("—", Units.fmtDeltaTempF(v))
            assertEquals("—", Units.fmtMiles(v))
            assertEquals("—", Units.fmtCal(v))
            assertEquals("—", Units.fmtDurationSeconds(v))
        }

        assertEquals(0 to 0, Units.mToFeetInches(Double.NaN))
        assertEquals(0 to 0, Units.mToFeetInches(Double.POSITIVE_INFINITY))
        assertEquals(0 to 0, Units.mToFeetInches(Double.NEGATIVE_INFINITY))
    }

    @Test
    fun `VitalKind TEMP displays Fahrenheit while NightRow stays in Celsius`() {
        assertEquals("°F", VitalKind.TEMP.unit)
        val night = NightRow(
            ymd = "2026-03-01",
            start = "23:10",
            end = "07:05",
            inBedH = 7.9,
            skinTemp = 36.5,
        )
        val nonFinite = NightRow(
            ymd = "2026-02-28",
            start = "23:00",
            end = "06:30",
            inBedH = 7.5,
            skinTemp = Double.NaN,
        )
        val summary = Summary(nights = listOf(night, nonFinite))
        // Storage remains strictly SI
        assertEquals(36.5, summary.nights[0].skinTemp!!, 1e-9)
        // Display series converts to Fahrenheit and drops non-finite samples
        val series = VitalKind.TEMP.series(summary)
        assertEquals(1, series.size)
        assertEquals("2026-03-02", series[0].date)
        assertEquals(97.7, series[0].value, 1e-9)
    }
}
