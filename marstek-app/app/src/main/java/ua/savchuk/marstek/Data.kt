package ua.savchuk.marstek

import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

/** Latest answer of every read method. */
class Snapshot {
    private val answers = mutableMapOf<String, JSONObject>()

    /** For firmware that reports AC port power with the opposite sign. */
    var invertOngrid = false

    fun put(method: String, result: JSONObject) {
        answers[method] = result
    }

    fun clear() = answers.clear()

    fun has(method: String) = method in answers

    fun raw(method: String): JSONObject? = answers[method]

    fun all(): Map<String, JSONObject> = answers

    fun number(method: String, key: String): Double? {
        val data = answers[method] ?: return null
        return if (data.isNull(key)) null else data.optString(key).toDoubleOrNull()
    }

    fun text(method: String, key: String): String? {
        val data = answers[method] ?: return null
        return if (data.isNull(key)) null else data.optString(key).ifEmpty { null }
    }

    fun flag(method: String, key: String): Boolean? {
        val data = answers[method] ?: return null
        if (data.isNull(key)) return null
        return data.optBoolean(key, data.optInt(key) == 1)
    }

    val soc get() = number("Bat.GetStatus", "soc") ?: number("ES.GetStatus", "bat_soc")
        ?: number("ES.GetMode", "bat_soc")

    val solar get() = number("ES.GetStatus", "pv_power") ?: number("PV.GetStatus", "pv_power")

    /** Output of the AC port; positive means the station is giving power. */
    val ongrid: Double?
        get() {
            val value = number("ES.GetStatus", "ongrid_power") ?: number("ES.GetMode", "ongrid_power")
            return if (invertOngrid) value?.let { -it } else value
        }

    val offgrid get() = number("ES.GetStatus", "offgrid_power") ?: number("ES.GetMode", "offgrid_power")

    /** Grid draw measured by the CT meter; negative means export. */
    val meter get() = if (number("EM.GetStatus", "ct_state") == 0.0) null else number("EM.GetStatus", "total_power")

    /**
     * Positive means charging. The API does not define the sign of bat_power,
     * so the balance of the other flows is used instead.
     */
    val batteryFlow: Double?
        get() {
            val out = ongrid ?: return null
            return (solar ?: 0.0) - out - (offgrid ?: 0.0)
        }

    val capacity get() = number("Bat.GetStatus", "rated_capacity") ?: number("ES.GetStatus", "bat_cap")
}

object Format {
    fun number(value: Double, digits: Int = 2): String =
        if (value % 1.0 == 0.0) String.format(Locale.ROOT, "%.0f", value)
        else String.format(Locale.ROOT, "%.${digits}f", value)

    fun power(watts: Double?): String = when {
        watts == null -> "—"
        abs(watts) >= 1000 -> String.format(Locale.ROOT, "%.2f кВт", watts / 1000)
        else -> "${number(watts, 0)} Вт"
    }

    fun energy(wattHours: Double?): String = when {
        wattHours == null -> "—"
        abs(wattHours) >= 1000 -> String.format(Locale.ROOT, "%.2f кВт·год", wattHours / 1000)
        else -> "${number(wattHours, 0)} Вт·год"
    }

    fun duration(hours: Double): String {
        val minutes = (hours * 60).toInt()
        return if (minutes >= 60) "${minutes / 60} год ${minutes % 60} хв" else "$minutes хв"
    }
}
