package ua.savchuk.marstek

import android.widget.LinearLayout

fun MainActivity.overview(root: LinearLayout) = with(ui) {
    if (!configured) {
        welcome(root)
        return@with
    }
    for ((message, color) in alerts()) {
        root.card { add(text(message, 14f, color, true)) }
    }
    root.card {
        add(FlowView(this@overview, p).also {
            it.soc = snapshot.soc
            it.battery = snapshot.batteryFlow
            it.solar = snapshot.solar
            it.ongrid = snapshot.ongrid
            it.offgrid = snapshot.offgrid
            it.meter = snapshot.meter
        })
    }

    val remaining = snapshot.number("Bat.GetStatus", "bat_capacity")
    val rated = snapshot.capacity
    val temp = snapshot.number("Bat.GetStatus", "bat_temp")
    root.tiles(
        listOf(
            Triple("Енергії в батареї", Format.energy(remaining), p.accent),
            estimate(remaining, rated).let { Triple(it.first, it.second, p.text) },
            Triple("Температура", temp?.let { "${Format.number(it, 1)} °C" } ?: "—", p.text),
            Triple(
                "Здоров'я батареї",
                snapshot.number("Bat.GetStatus", "bat_soh")?.let { "${Format.number(it, 0)} %" } ?: "—",
                p.text,
            ),
        ),
    )

    root.section("Сьогодні")
    fun today(key: String) = snapshot.number("Energy.GetData", key)?.times(10)
    root.tiles(
        listOf(
            Triple("Заряджено", Format.energy(today("day_charge")), p.solar),
            Triple("Віддано", Format.energy(today("day_discharge")), p.grid),
        ),
    )

    root.section("Режим роботи")
    root.card {
        add(text(modeName(snapshot.text("ES.GetMode", "mode")), 20f, p.accent, true))
        add(button("Змінити режим") { openTab(2) }, 12)
    }
}

private fun MainActivity.welcome(root: LinearLayout) = with(ui) {
    root.card(24) {
        add(text("Ласкаво просимо", 22f, p.text, true))
        add(text("1. Телефон і станція — в одній Wi-Fi мережі.\n" +
            "2. В офіційному застосунку Marstek увімкніть Open API.\n" +
            "3. Знайдіть станцію автоматично або введіть її IP.", 14f, p.muted), 8)
        add(button("Знайти станцію", primary = true) { discover() }, 16)
        add(button("Ввести IP вручну") { connectionForm() }, 8)
        add(button("Подивитися демо", color = p.accent) {
            prefs.edit().putBoolean("demo", true).apply()
            reconnect()
        }, 8)
    }
}

private fun MainActivity.alerts(): List<Pair<String, Int>> {
    val list = mutableListOf<Pair<String, Int>>()
    if (!online && updatedAt != null) list.add("Зв'язок втрачено. Показано дані на $updatedAt." to ui.p.danger)
    snapshot.soc?.let { if (it <= 15) list.add("Низький заряд батареї: ${it.toInt()} %" to ui.p.solar) }
    snapshot.number("Bat.GetStatus", "bat_temp")?.let {
        if (it >= 45) list.add("Висока температура батареї: ${Format.number(it, 1)} °C" to ui.p.danger)
        if (it <= 0) list.add("Мороз: заряджання LiFePO4 нижче 0 °C небезпечне" to ui.p.danger)
    }
    if (errors().isNotEmpty()) list.add("Станція повідомляє про помилки — див. «Пристрій»" to ui.p.danger)
    return list
}

fun MainActivity.errors(): List<Pair<String, String>> =
    listOf("EMS_ERR", "BMS_ERR", "INV_ERR", "MPPT_ERR").mapNotNull { key ->
        val value = snapshot.text("Err.Get", key) ?: return@mapNotNull null
        if (value == "0" || value == "0x0") null else key to value
    }

/** Time until full while charging, or until the reserve while discharging. */
private fun MainActivity.estimate(remaining: Double?, rated: Double?): Pair<String, String> {
    val flow = snapshot.batteryFlow
    if (remaining == null || rated == null || flow == null) return "Прогноз" to "—"
    val reserve = rated * (1 - (snapshot.number("Sys.GetInfo", "dod") ?: 100.0) / 100)
    return when {
        flow > 30 -> "До повного" to Format.duration((rated - remaining).coerceAtLeast(0.0) / flow)
        flow < -30 -> "Вистачить на" to Format.duration((remaining - reserve).coerceAtLeast(0.0) / -flow)
        else -> "Прогноз" to "Очікування"
    }
}

fun modeName(mode: String?) = when (mode) {
    null -> "—"
    "Auto" -> "Авто (самоспоживання)"
    "AI" -> "AI-оптимізація"
    "Manual" -> "Ручний розклад"
    "Passive" -> "Пасивний"
    "UPS" -> "UPS (резерв)"
    else -> mode
}
