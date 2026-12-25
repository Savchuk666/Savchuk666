package ua.savchuk.marstek

import android.text.InputType
import android.widget.LinearLayout
import java.util.Locale

fun MainActivity.analytics(root: LinearLayout) = with(ui) {
    val periods = listOf(1 to "1 год", 6 to "6 год", 24 to "24 год", 168 to "7 днів")
    root.chips(periods.map { it.second }, periods.indexOfFirst { it.first == chartHours }, 14) {
        chartHours = periods[it].first
        render()
    }
    val to = System.currentTimeMillis()
    val from = to - chartHours * 3_600_000L
    val samples = history.since(from)

    fun chart(title: String, column: Int, color: Int, unit: String, max: Float? = null) {
        // Long periods hold thousands of readings; thin them out for drawing.
        val all = samples.filter { !it.values[column].isNaN() }.map { it.time to it.values[column] }
        val points = all.filterIndexed { i, _ -> i % (all.size / 600 + 1) == 0 }
        root.card {
            val line = row()
            line.addView(text(title, 15f, p.text, true), LinearLayout.LayoutParams(0, -2, 1f))
            all.lastOrNull()?.let { line.addView(text("${it.second.toInt()} $unit", 15f, color, true)) }
            add(line)
            add(ChartView(this@analytics, p, points, from, to, color, unit, max), 8)
            if (all.isNotEmpty()) {
                val values = all.map { it.second }
                add(text("мін ${values.minOrNull()!!.toInt()} · сер ${values.average().toInt()} · " +
                    "макс ${values.maxOrNull()!!.toInt()} $unit", 12f, p.muted), 4)
            }
        }
    }
    chart("Заряд батареї", Sample.SOC, p.accent, "%", 100f)
    chart("Батарея (+ заряд / − розряд)", Sample.BATTERY, p.accent, "Вт")
    chart("Сонячна генерація", Sample.SOLAR, p.solar, "Вт")
    chart("AC порт", Sample.OUTPUT, p.grid, "Вт")
    chart("Лічильник (+ з мережі / − в мережу)", Sample.METER, p.grid, "Вт")
    chart("Температура", Sample.TEMP, p.danger, "°C")

    fun energy(method: String, key: String, scale: Double) = snapshot.number(method, key)?.times(scale)
    fun day(key: String) = energy("Energy.GetData", key, 10.0)

    root.section("Заряд і розряд")
    root.card {
        for ((title, prefix) in listOf("Сьогодні" to "day", "Місяць" to "mon", "Весь час" to "total")) {
            info(title, "↓ ${Format.energy(day("${prefix}_charge"))}\n↑ ${Format.energy(day("${prefix}_discharge"))}")
        }
        val charged = day("total_charge")
        val discharged = day("total_discharge")
        if (charged != null && discharged != null && charged > 0) {
            info("ККД циклу", String.format(Locale.ROOT, "%.1f %%", discharged / charged * 100))
        }
        val rated = snapshot.capacity
        if (discharged != null && rated != null && rated > 0) {
            info("Еквівалентні цикли", Format.number(discharged / rated, 1))
        }
    }

    root.section("Економія за тарифом")
    root.card {
        val dayPrice = prefs.getFloat("price_day", 4.32f).toDouble()
        val nightPrice = prefs.getFloat("price_night", 2.16f).toDouble()
        for ((title, prefix) in listOf("Сьогодні" to "day", "Місяць" to "mon", "Весь час" to "total")) {
            val charged = day("${prefix}_charge")
            val discharged = day("${prefix}_discharge")
            val saved = if (charged == null || discharged == null) "—"
            else String.format(Locale.ROOT, "%.2f грн", (discharged * dayPrice - charged * nightPrice) / 1000)
            info(title, saved, p.accent)
        }
        add(text("Оцінка: віддана енергія × денний тариф мінус спожита × нічний. " +
            "Заряд від сонця коштує дешевше, тож реальна вигода більша.", 12f, p.muted), 4)
        add(button("Тарифи: день ${Format.number(dayPrice)}, ніч ${Format.number(nightPrice)} грн") { tariffForm() }, 10)
    }

    root.section("Накопичена енергія")
    root.card {
        info("Сонце", Format.energy(energy("ES.GetStatus", "total_pv_energy", 10.0)))
        info("Віддано в мережу", Format.energy(energy("ES.GetStatus", "total_grid_output_energy", 1.0)))
        info("Взято з мережі", Format.energy(energy("ES.GetStatus", "total_grid_input_energy", 1.0)))
        info("Навантаження", Format.energy(energy("ES.GetStatus", "total_load_energy", 1.0)))
        info("Вхід батареї", Format.energy(energy("Bat.GetStatus", "bat_total_input_energy", 100.0)))
        info("Вихід батареї", Format.energy(energy("Bat.GetStatus", "bat_total_output_energy", 100.0)))
        info("Резервний вхід", Format.energy(energy("Bat.GetStatus", "backup_input_energy", 1.0)))
        info("Резервний вихід", Format.energy(energy("Bat.GetStatus", "backup_output_energy", 1.0)))
    }

    root.section("Історія")
    root.card {
        add(text("Записів: ${history.size}. Історія пишеться, поки застосунок відкритий, " +
            "і зберігається 7 днів.", 12f, p.muted))
        add(button("Експорт у CSV") { exportCsv() }, 10)
        add(button("Очистити історію", color = p.danger) {
            confirm("Очистити історію?", "Записані графіки буде видалено.", "Видалити") {
                history.clear()
                render()
            }
        }, 8)
    }
}

private fun MainActivity.tariffForm() = with(ui) {
    form("Тарифи, грн за кВт·год", "Зберегти") {
        val type = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val day = field("Денний", prefs.getFloat("price_day", 4.32f).toString(), type)
        val night = field("Нічний", prefs.getFloat("price_night", 2.16f).toString(), type)
        val submit: () -> Boolean = {
            val d = day.text.toString().replace(',', '.').toFloatOrNull()
            val n = night.text.toString().replace(',', '.').toFloatOrNull()
            if (d == null) day.error = "Введіть число"
            if (n == null) night.error = "Введіть число"
            if (d != null && n != null) {
                prefs.edit().putFloat("price_day", d).putFloat("price_night", n).apply()
                render()
            }
            d != null && n != null
        }
        submit
    }
}
