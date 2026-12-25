package ua.savchuk.marstek

import org.json.JSONObject

/** Parameters for ES.SetMode. */
object Modes {
    private fun wrap(mode: String, key: String, config: JSONObject): JSONObject =
        JSONObject().put("id", 0).put("config", JSONObject().put("mode", mode).put(key, config))

    fun auto() = wrap("Auto", "auto_cfg", JSONObject().put("enable", 1))

    fun ai() = wrap("AI", "ai_cfg", JSONObject().put("enable", 1))

    fun ups() = wrap("UPS", "ups_cfg", JSONObject().put("enable", 1))

    fun passive(power: Int, seconds: Int) =
        wrap("Passive", "passive_cfg", JSONObject().put("power", power).put("cd_time", seconds))

    fun manual(slot: Slot) = wrap(
        "Manual", "manual_cfg",
        JSONObject().put("time_num", slot.index).put("start_time", slot.start).put("end_time", slot.end)
            .put("week_set", slot.weekSet).put("power", slot.power).put("enable", if (slot.enabled) 1 else 0),
    )

    /** Bit 0 is Monday. */
    fun weekSet(days: List<Boolean>): Int =
        days.foldIndexed(0) { i, mask, on -> if (on) mask or (1 shl i) else mask }

    fun isTime(text: String) = Regex("([01]\\d|2[0-3]):[0-5]\\d").matches(text)

    /**
     * Charge at night, discharge by day. A period crossing midnight is split in two
     * because the API does not say that a slot may wrap around.
     */
    fun nightTariff(nightStart: String, nightEnd: String, charge: Int, discharge: Int): List<Slot> {
        val slots = mutableListOf<Slot>()
        fun add(from: String, to: String, power: Int) {
            if (from != to) slots.add(Slot(slots.size, from, to, 127, power, true))
        }
        if (nightStart > nightEnd) {
            add(nightStart, "23:59", -charge)
            add("00:00", nightEnd, -charge)
            add(nightEnd, nightStart, discharge)
        } else {
            add(nightStart, nightEnd, -charge)
            add(nightEnd, "23:59", discharge)
            add("00:00", nightStart, discharge)
        }
        return slots
    }
}

/** One manual schedule slot. Positive power normally discharges, negative charges. */
data class Slot(
    val index: Int,
    val start: String,
    val end: String,
    val weekSet: Int,
    val power: Int,
    val enabled: Boolean,
) {
    fun days(): String = when (weekSet and 127) {
        127 -> "Щодня"
        31 -> "Будні"
        96 -> "Вихідні"
        else -> listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Нд")
            .filterIndexed { i, _ -> weekSet and (1 shl i) != 0 }.joinToString(" ")
    }

    companion object {
        /** Reads `tim_0:8|0|18|0|127|100|1 tim_1:...` as returned by ES.GetMode. */
        fun parse(config: String): List<Slot> = Regex("tim_(\\d+):([-\\d|]+)").findAll(config).mapNotNull {
            val n = it.groupValues[2].split('|').mapNotNull(String::toIntOrNull)
            if (n.size < 7) return@mapNotNull null
            Slot(
                it.groupValues[1].toInt(), "%02d:%02d".format(n[0], n[1]), "%02d:%02d".format(n[2], n[3]),
                n[4], n[5], n[6] == 1,
            )
        }.toList()
    }
}
