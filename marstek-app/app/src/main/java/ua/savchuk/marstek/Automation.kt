package ua.savchuk.marstek

import org.json.JSONArray
import org.json.JSONObject

enum class Trigger(val title: String, val unit: String) {
    SOC_ABOVE("Заряд станції вище", "%"),
    SOC_BELOW("Заряд станції нижче", "%"),
    SOLAR_ABOVE("Сонце виробляє більше", "Вт"),
    EXPORT_ABOVE("Надлишок (віддача в мережу) більше", "Вт"),
    TIME("За часом", ""),
}

data class Rule(
    val id: Long,
    val deviceId: String,
    val deviceName: String,
    val code: String,
    val trigger: Trigger,
    val threshold: Int = 0,
    val from: String = "23:00",
    val to: String = "07:00",
    /** State to set when the condition becomes true. */
    val turnOn: Boolean = true,
    /** Set the opposite state when the condition ends. */
    val revert: Boolean = true,
    /** Consumption of the appliance, so that switching it on does not end the surplus. */
    val loadWatts: Int = 0,
    val enabled: Boolean = true,
) {
    fun describe(): String {
        val condition = when (trigger) {
            Trigger.TIME -> "$from–$to"
            else -> "${trigger.title} $threshold ${trigger.unit}"
        }
        val action = if (turnOn) "увімкнути" else "вимкнути"
        val back = if (revert) ", потім назад" else ""
        return "$condition → $action$back"
    }

    /**
     * Whether the condition holds, or null when there is no data to decide.
     * `active` is the previous answer: thresholds are relaxed while it is true.
     */
    fun matches(reading: Reading, active: Boolean): Boolean? = when (trigger) {
        Trigger.SOC_ABOVE -> reading.soc?.let { it > threshold - if (active) SOC_MARGIN else 0 }
        Trigger.SOC_BELOW -> reading.soc?.let { it < threshold + if (active) SOC_MARGIN else 0 }
        Trigger.SOLAR_ABOVE -> reading.solar?.let { it > threshold * if (active) 0.8 else 1.0 }
        Trigger.EXPORT_ABOVE -> reading.meter?.let {
            val surplus = -it + if (active && turnOn) loadWatts else 0
            surplus > threshold * if (active) 0.5 else 1.0
        }
        // "from" later than "to" means the period runs over midnight.
        Trigger.TIME -> if (from <= to) reading.time >= from && reading.time < to
        else reading.time >= from || reading.time < to
    }

    fun json(): JSONObject = JSONObject().put("id", id).put("device", deviceId).put("name", deviceName)
        .put("code", code).put("trigger", trigger.name).put("threshold", threshold).put("from", from)
        .put("to", to).put("on", turnOn).put("revert", revert).put("load", loadWatts).put("enabled", enabled)

    companion object {
        const val SOC_MARGIN = 5

        fun list(text: String): List<Rule> = JSONArray(text.ifEmpty { "[]" }).let { array ->
            (0 until array.length()).map {
                val o = array.getJSONObject(it)
                Rule(
                    o.getLong("id"), o.getString("device"), o.getString("name"), o.getString("code"),
                    Trigger.valueOf(o.getString("trigger")), o.getInt("threshold"), o.getString("from"),
                    o.getString("to"), o.getBoolean("on"), o.getBoolean("revert"), o.getInt("load"),
                    o.getBoolean("enabled"),
                )
            }
        }

        fun text(rules: List<Rule>) = JSONArray(rules.map { it.json() }).toString()
    }
}

/** Station state that rules look at; `time` is "HH:mm". */
data class Reading(val soc: Double?, val solar: Double?, val meter: Double?, val time: String)

/**
 * Acts only when a condition changes, so a device switched by hand stays that way
 * until the next change. Switching a rule again needs `holdMs` to pass.
 */
class Automation(private val holdMs: Long = 5 * 60_000L, saved: String = "") {
    private class State(var active: Boolean = false, var changedAt: Long? = null)

    private val states = HashMap<Long, State>()

    init {
        // Restored after a restart, so an appliance switched on earlier still gets switched off.
        for (entry in saved.split(';')) {
            val parts = entry.split(',')
            val id = parts[0].toLongOrNull() ?: continue
            states[id] = State(parts.getOrNull(1) == "1", parts.getOrNull(2)?.toLongOrNull())
        }
    }

    fun save(): String = states.entries.joinToString(";") { (id, s) ->
        "$id,${if (s.active) 1 else 0},${s.changedAt ?: ""}"
    }

    fun run(rules: List<Rule>, reading: Reading, now: Long, switch: (Rule, Boolean) -> Boolean) {
        states.keys.retainAll(rules.filter { it.enabled }.map { it.id }.toSet())
        for (rule in rules) {
            if (!rule.enabled) continue
            val state = states.getOrPut(rule.id) { State() }
            val active = rule.matches(reading, state.active) ?: continue
            if (active == state.active) continue
            if (state.changedAt?.let { now - it < holdMs } == true) continue
            val command = if (active) rule.turnOn else if (rule.revert) !rule.turnOn else null
            // A failed command is retried on the next run.
            if (command != null && !switch(rule, command)) continue
            state.active = active
            state.changedAt = now
        }
    }
}
