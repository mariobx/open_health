package md.thomas.openoura.data

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * US Imperial display conversions and formatters.
 *
 * Storage and Rust summary math stay strictly in SI units (°C, metres, kg, kcal) so
 * SQLite, `profile.json`, and `oura-summary` remain 100% compatible with upstream.
 * Only user-facing readouts, chart axes, and form inputs convert through this helper.
 */
object Units {

    private const val METERS_PER_MILE = 1609.344
    private const val METERS_PER_INCH = 0.0254
    private const val LBS_PER_KG = 2.20462262185

    /** Absolute Celsius to Fahrenheit. */
    fun cToF(celsius: Double): Double = celsius * 9.0 / 5.0 + 32.0

    /** Temperature delta/deviation in Celsius to delta Fahrenheit (no +32 offset). */
    fun deltaCToF(deltaCelsius: Double): Double = deltaCelsius * 9.0 / 5.0

    /** Metres to statute miles. */
    fun mToMiles(metres: Double): Double = metres / METERS_PER_MILE

    /** Kilograms to pounds. */
    fun kgToLbs(kg: Double): Double = kg * LBS_PER_KG

    /** Pounds to kilograms. */
    fun lbsToKg(lbs: Double): Double = lbs / LBS_PER_KG

    /** Metres to whole (feet, inches), normalizing 12 in -> +1 ft. */
    fun mToFeetInches(metres: Double): Pair<Int, Int> {
        if (!metres.isFinite() || metres <= 0.0) return 0 to 0
        val totalInches = (metres / METERS_PER_INCH).roundToInt().coerceAtLeast(0)
        return (totalInches / 12) to (totalInches % 12)
    }

    /** Feet + inches to metres. */
    fun ftInToMeters(feet: Int, inches: Int): Double =
        (feet.coerceAtLeast(0).toLong() * 12L + inches.coerceAtLeast(0).toLong()) * METERS_PER_INCH

    /** Format Celsius input as Fahrenheit number only (e.g. `97.5`). */
    fun fmtTempFNumber(celsius: Double?, decimals: Int = 1): String {
        if (celsius == null || !celsius.isFinite()) return "—"
        return "%.${decimals.coerceAtLeast(0)}f".format(cToF(celsius))
    }

    /** Format Celsius input as Fahrenheit with unit (e.g. `97.5°F`). */
    fun fmtTempF(celsius: Double?, decimals: Int = 1): String {
        if (celsius == null || !celsius.isFinite()) return "—"
        return "%.${decimals.coerceAtLeast(0)}f°F".format(cToF(celsius))
    }

    /** Format Celsius deviation input as signed delta Fahrenheit (e.g. `+0.5°F`, `-0.4°F`). */
    fun fmtDeltaTempF(deltaCelsius: Double?, decimals: Int = 1): String {
        if (deltaCelsius == null || !deltaCelsius.isFinite()) return "—"
        val df = deltaCToF(deltaCelsius)
        val normalized = if (abs(df) < 1e-12) 0.0 else df
        val sign = if (normalized >= 0.0) "+" else "-"
        return "$sign%.${decimals.coerceAtLeast(0)}f°F".format(abs(normalized))
    }

    /** Format metres as miles (e.g. `3.4 mi`). */
    fun fmtMiles(metres: Double?): String {
        if (metres == null || !metres.isFinite()) return "—"
        return "%.1f mi".format(mToMiles(metres))
    }

    /** Format dietary/active calories with US `cal` label (e.g. `412 cal`). */
    fun fmtCal(kcal: Double?): String {
        if (kcal == null || !kcal.isFinite()) return "—"
        return "${kcal.roundToInt()} cal"
    }

    /** Format a duration stored in seconds (e.g. post-onset awake seconds) cleanly. */
    fun fmtDurationSeconds(seconds: Double?): String {
        if (seconds == null || !seconds.isFinite()) return "—"
        val totalSec = abs(seconds).roundToLong()
        val sign = if (seconds < 0.0) "-" else ""
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return when {
            hours > 0L -> "$sign${hours}h ${"%02d".format(mins)}m"
            mins > 0L -> "$sign${mins}m"
            else -> "$sign${secs}s"
        }
    }
}
