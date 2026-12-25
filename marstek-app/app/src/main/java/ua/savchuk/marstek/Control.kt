package ua.savchuk.marstek

import android.text.InputType
import android.widget.CheckBox
import android.widget.LinearLayout
import org.json.JSONObject
import java.util.Calendar

fun MainActivity.control(root: LinearLayout) = with(ui) {
    val mode = snapshot.text("ES.GetMode", "mode")

    root.section("Режим роботи · ${modeName(mode)}")
    root.card {
        fun option(key: String, title: String, detail: String, run: () -> Unit) =
            action((if (mode == key) "✓  " else "") + title, detail, if (mode == key) p.accent else p.text, run)
        option("Auto", "Авто", "Самоспоживання за даними лічильника CT") {
            command("Режим «Авто»", "ES.SetMode", Modes.auto())
        }
        option("AI", "AI-оптимізація", "Станція сама планує заряд і розряд") {
            command("Режим «AI»", "ES.SetMode", Modes.ai())
        }
        option("UPS", "UPS", "Тримати резерв на випадок відключень") {
            command("Режим «UPS»", "ES.SetMode", Modes.ups(), "Є не в усіх моделях і прошивках.")
        }
        option("Manual", "Ручний розклад", "До 10 періодів за часом і днями тижня") { slotForm(0) }
        option("Passive", "Пасивний", "Задана потужність на заданий час") { passiveForm(100, 60) }
    }

    root.section("Швидкі дії")
    val quick = row()
    quick.weighted(button("Заряджати", color = p.solar) { passiveForm(-500, 60) })
    quick.weighted(button("Розряджати", color = p.grid) { passiveForm(500, 60) }, 8)
    quick.weighted(button("Пауза", color = p.muted) { passiveForm(0, 60) }, 8)
    root.add(quick, 10)

    root.section("Розклад")
    root.card {
        val slots = slots()
        if (slots.isEmpty()) add(text("Слотів ще немає.", 14f, p.muted))
        for (slot in slots) {
            val kind = if (slot.power < 0) "заряд" else "розряд"
            action(
                "${slot.index + 1}.  ${slot.start} – ${slot.end}" + if (slot.enabled) "" else "  (вимк.)",
                "${slot.days()} · $kind ${Math.abs(slot.power)} Вт",
                if (slot.enabled) p.text else p.muted,
            ) { slotForm(slot.index) }
        }
        add(button("Додати слот") {
            val used = slots().map { it.index }.toSet()
            slotForm((0..9).firstOrNull { it !in used } ?: 9)
        }, 8)
        add(button("Нічний тариф за один крок", primary = true) { tariffScheduleForm() }, 8)
        if (slots.any { it.enabled }) {
            add(button("Вимкнути всі слоти", color = p.danger) {
                val off = slots().filter { it.enabled }.map { it.copy(enabled = false) }
                confirm("Вимкнути всі слоти?", "Буде вимкнено: ${off.size}") {
                    send("Слоти вимкнено", off.map { "ES.SetMode" to Modes.manual(it) }) { saveSlots(off) }
                }
            }, 8)
        }
    }

    batterySettings(root)
    systemCommands(root)
}

// ---- Schedule ----

/** The station reports slots only in Manual mode, so also remember what was sent. */
private fun MainActivity.slotKey() = "slots:" + if (demo) "demo" else host

private fun MainActivity.savedSlots() = Slot.parse(prefs.getString(slotKey(), "").orEmpty())

private fun MainActivity.slots(): List<Slot> {
    val remote = snapshot.text("ES.GetMode", "manual_cfg")?.let(Slot::parse)
        ?.filter { it.start != it.end }
    return (remote ?: savedSlots()).sortedBy { it.index }
}

private fun MainActivity.saveSlots(changed: List<Slot>) {
    val all = savedSlots().associateBy { it.index } + changed.associateBy { it.index }
    val text = all.values.joinToString(" ") {
        val time = it.start.replace(':', '|') + "|" + it.end.replace(':', '|')
        "tim_${it.index}:$time|${it.weekSet}|${it.power}|${if (it.enabled) 1 else 0}"
    }
    prefs.edit().putString(slotKey(), text).apply()
}

private fun MainActivity.slotForm(index: Int) = with(ui) {
    val old = slots().firstOrNull { it.index == index }
    form("Слот ${index + 1}") {
        val start = field("Початок (ГГ:ХХ)", old?.start ?: "08:00", InputType.TYPE_CLASS_DATETIME)
        val end = field("Кінець (ГГ:ХХ)", old?.end ?: "18:00", InputType.TYPE_CLASS_DATETIME)
        val power = slider("Потужність (− заряд, + розряд)", -powerLimit, powerLimit, old?.power ?: 200, 50) {
            signedPower(it)
        }
        val days = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Нд").mapIndexed { i, name ->
            CheckBox(this@slotForm).apply {
                text = name
                setTextColor(p.text)
                isChecked = (old?.weekSet ?: 127) and (1 shl i) != 0
            }.also { add(it) }
        }
        val enabled = CheckBox(this@slotForm).apply {
            text = "Слот увімкнено"
            setTextColor(p.text)
            isChecked = old?.enabled ?: true
        }
        add(enabled, 8)
        val submit: () -> Boolean = {
            val from = start.text.toString().trim()
            val to = end.text.toString().trim()
            val week = Modes.weekSet(days.map { it.isChecked })
            if (!Modes.isTime(from)) start.error = "формат 08:00"
            if (!Modes.isTime(to)) end.error = "формат 18:00"
            days[0].error = if (week == 0) "Оберіть хоча б один день" else null
            val valid = Modes.isTime(from) && Modes.isTime(to) && week != 0
            if (valid) {
                val slot = Slot(index, from, to, week, power(), enabled.isChecked)
                command(
                    "Слот ${index + 1}: $from–$to, ${signedPower(slot.power)}",
                    "ES.SetMode", Modes.manual(slot),
                ) { saveSlots(listOf(slot)) }
            }
            valid
        }
        submit
    }
}

private fun MainActivity.tariffScheduleForm() = with(ui) {
    form("Нічний тариф") {
        add(text("Заряд вночі, розряд удень. Слоти 1–3 буде перезаписано.", 13f, p.muted))
        val start = field("Ніч починається", "23:00", InputType.TYPE_CLASS_DATETIME)
        val end = field("Ніч закінчується", "07:00", InputType.TYPE_CLASS_DATETIME)
        val charge = slider("Потужність заряду", 100, powerLimit, 800, 50) { "$it Вт" }
        val discharge = slider("Потужність розряду", 100, powerLimit, 500, 50) { "$it Вт" }
        val submit: () -> Boolean = {
            val from = start.text.toString().trim()
            val to = end.text.toString().trim()
            if (!Modes.isTime(from)) start.error = "формат 23:00"
            if (!Modes.isTime(to) || to == from) end.error = "формат 07:00"
            val valid = Modes.isTime(from) && Modes.isTime(to) && from != to
            if (valid) {
                val active = Modes.nightTariff(from, to, charge(), discharge())
                // Always rewrite three slots, so none from an earlier setup stays active.
                val slots = active + (active.size until 3).map { Slot(it, "00:00", "00:01", 127, 0, false) }
                val summary = active.joinToString("\n") { "${it.start}–${it.end}: ${signedPower(it.power)}" }
                confirm("Записати розклад?", summary) {
                    send("Нічний тариф налаштовано", slots.map { "ES.SetMode" to Modes.manual(it) }) {
                        saveSlots(slots)
                    }
                }
            }
            valid
        }
        submit
    }
}

private fun signedPower(watts: Int) = when {
    watts < 0 -> "заряд ${-watts} Вт"
    watts > 0 -> "розряд $watts Вт"
    else -> "0 Вт"
}

private fun MainActivity.passiveForm(watts: Int, minutes: Int) = with(ui) {
    form("Пасивний режим") {
        add(text("Зазвичай «+» — розряд, «−» — заряд. Спершу перевірте на малій потужності.", 13f, p.muted))
        val power = slider("Потужність", -powerLimit, powerLimit, watts, 50) { signedPower(it) }
        val time = slider("Тривалість", 5, 720, minutes, 5) { Format.duration(it / 60.0) }
        val submit: () -> Boolean = {
            val w = power()
            val m = time()
            command("Пасивний: ${signedPower(w)} на ${Format.duration(m / 60.0)}", "ES.SetMode",
                Modes.passive(w, m * 60))
            true
        }
        submit
    }
}

// ---- Settings of the station ----

private fun id0() = JSONObject().put("id", 0)

private fun MainActivity.batterySettings(root: LinearLayout) = with(ui) {
    fun sys(key: String) = snapshot.number("Sys.GetInfo", key)?.toInt()

    root.section("Батарея та потужність")
    root.card {
        val dod = sys("dod")
        action("Глибина розряду (DOD)", dod?.let { "Зараз $it %, резерв ${100 - it} %" } ?: "30–88 %") {
            form("Глибина розряду") {
                add(text("Менша глибина — більший запас на випадок відключення і довший ресурс.", 13f, p.muted))
                val value = slider("DOD", 30, 88, dod ?: 88, 1) { "$it %" }
                val submit: () -> Boolean = {
                    val v = value()
                    command("Глибина розряду $v %", "DOD.SET", id0().put("value", v))
                    true
                }
                submit
            }
        }
        val max = sys("max_charge_power")
        action("Макс. потужність заряду", max?.let { "Зараз $it Вт" } ?: "") {
            form("Потужність заряду") {
                val value = slider("Ліміт", 100, powerLimit, max ?: 800, 50) { "$it Вт" }
                val submit: () -> Boolean = {
                    val v = value()
                    command("Заряд не більше $v Вт", "Set.MaxChargePower", id0().put("power", v))
                    true
                }
                submit
            }
        }
        val versions = listOf("2500 Вт", "800 Вт", "600 Вт", "2200 Вт (Venus D)", "1200 Вт (Venus A)", "1500 Вт (Venus A)")
        val current = sys("set_ver")
        action("Номінальна вихідна потужність", current?.let { versions.getOrNull(it) } ?: "Версія інвертора") {
            choose("Вихідна потужність", versions) {
                command(
                    "Вихідна потужність ${versions[it]}", "Set.Ver", id0().put("version", it),
                    "У багатьох країнах віддачу в розетку обмежено законом (часто 800 Вт), а проводка " +
                        "має витримувати обране навантаження. Обирайте лише значення для вашої моделі.",
                )
            }
        }
    }

    root.section("Світло та зв'язок")
    root.card {
        val led = sys("led_state")
        val ble = sys("ble_adv_en")
        fun switch(title: String, on: Boolean, method: String, key: String) = command(
            "$title: ${if (on) "увімкнути" else "вимкнути"}", method, id0().put(key, if (on) 1 else 0),
        )
        action("Світлодіоди", led?.let { if (it == 1) "Увімкнені" else "Вимкнені" } ?: "Стан невідомий") {
            choose("Світлодіоди", listOf("Увімкнути", "Вимкнути")) {
                switch("Світлодіоди", it == 0, "Led.Ctrl", "state")
            }
        }
        action("Видимість по Bluetooth", ble?.let { if (it == 1) "Увімкнена" else "Вимкнена" } ?: "Стан невідомий") {
            choose("Видимість по Bluetooth", listOf("Увімкнути", "Вимкнути")) {
                switch("Bluetooth", it == 0, "Ble.Adv", "enable")
            }
        }
    }
}

private fun MainActivity.systemCommands(root: LinearLayout) = with(ui) {
    root.section("Система")
    root.card {
        action("Синхронізувати час", "Встановити на станції час телефону") {
            val now = Calendar.getInstance()
            val params = id0()
                .put("year", now.get(Calendar.YEAR)).put("month", now.get(Calendar.MONTH) + 1)
                .put("day", now.get(Calendar.DAY_OF_MONTH)).put("hour", now.get(Calendar.HOUR_OF_DAY))
                .put("minute", now.get(Calendar.MINUTE)).put("second", now.get(Calendar.SECOND))
            command("Синхронізація часу", "Time.Set", params)
        }
        action("Перезавантажити", "EMS, інвертор або BMS") {
            val parts = listOf("EMS (керування)", "Інвертор", "BMS (батарея)")
            choose("Що перезавантажити", parts) {
                command("Перезавантаження: ${parts[it]}", "Sys.Reboot", id0().put("type", it + 1),
                    "Станція тимчасово перестане живити навантаження.")
            }
        }
        action("Скинути до заводських", "Незворотна дія", p.danger) { resetForm() }
    }
}

private fun MainActivity.resetForm() = with(ui) {
    form("Скидання до заводських") {
        add(text("Усі налаштування станції буде стерто, можливо доведеться заново підключати Wi-Fi. " +
            "Щоб продовжити, введіть слово СКИНУТИ.", 14f, p.danger))
        val word = field("Підтвердження", "")
        val keep = CheckBox(this@resetForm).apply {
            text = "Зберегти накопичену статистику"
            setTextColor(p.text)
            isChecked = true
        }
        add(keep, 8)
        val submit: () -> Boolean = {
            val ok = word.text.toString().trim() == "СКИНУТИ"
            if (!ok) word.error = "Введіть СКИНУТИ"
            else command("Заводське скидання", "Reset.Factory", id0().put("type", if (keep.isChecked) 2 else 1))
            ok
        }
        submit
    }
}
