package ua.savchuk.marstek

import android.text.InputType
import android.widget.LinearLayout
import org.json.JSONException
import org.json.JSONObject

fun MainActivity.device(root: LinearLayout) = with(ui) {
    fun LinearLayout.line(title: String, method: String, key: String, unit: String = "") {
        val value = snapshot.text(method, key)
        info(title, if (value == null) "—" else "$value $unit".trim())
    }

    root.section("Підключення")
    root.card {
        info("Станція", if (demo) "Демо" else if (host.isEmpty()) "Не вибрана" else "$host:$port")
        add(button("Знайти в мережі", primary = true) { discover() }, 8)
        add(button("Ввести IP і порт") { connectionForm() }, 8)
        toggle("Демо-режим", "Симульована станція без обладнання", demo) {
            prefs.edit().putBoolean("demo", it).apply()
            reconnect()
        }
    }

    if (configured) {
        root.section("Станція")
        root.card {
            line("Модель", "Marstek.GetDevice", "device")
            line("Прошивка", "Marstek.GetDevice", "ver")
            line("BLE MAC", "Marstek.GetDevice", "ble_mac")
            line("Wi-Fi MAC", "Marstek.GetDevice", "wifi_mac")
            val t = snapshot.raw("Time.Get")
            info("Час станції", t?.let {
                "%02d.%02d.%d %02d:%02d".format(
                    it.optInt("day"), it.optInt("month"), it.optInt("year"), it.optInt("hour"), it.optInt("minute"),
                )
            } ?: "—")
        }

        root.section("Версії")
        root.card {
            line("EMS", "Sys.GetInfo", "ems_app_ver")
            line("BMS", "Sys.GetInfo", "bms_ver")
            line("Інвертор", "Sys.GetInfo", "inv_ver")
            line("Завантажувач", "Sys.GetInfo", "boot_ver")
        }

        root.section("Мережа")
        root.card {
            line("Wi-Fi", "Wifi.GetStatus", "ssid")
            val rssi = snapshot.number("Wifi.GetStatus", "rssi")?.toInt()
            val quality = when {
                rssi == null -> "—"
                rssi >= -55 -> "$rssi дБм · відмінний"
                rssi >= -70 -> "$rssi дБм · добрий"
                else -> "$rssi дБм · слабкий"
            }
            info("Сигнал", quality)
            line("IP", "Wifi.GetStatus", "sta_ip")
            line("Шлюз", "Wifi.GetStatus", "sta_gate")
            line("Маска", "Wifi.GetStatus", "sta_mask")
            line("DNS", "Wifi.GetStatus", "sta_dns")
            line("Bluetooth", "BLE.GetStatus", "state")
        }

        root.section("Батарея")
        root.card {
            line("Номінальна ємність", "Bat.GetStatus", "rated_capacity", "Вт·год")
            info("Заряджання", allowed(snapshot.flag("Bat.GetStatus", "charg_flag")))
            info("Розряджання", allowed(snapshot.flag("Bat.GetStatus", "dischrg_flag")))
        }

        if (snapshot.has("PV.GetStatus")) {
            root.section("Сонячні входи")
            root.card {
                for (i in 1..4) {
                    fun value(key: String) = snapshot.number("PV.GetStatus", "pv${i}_$key")?.let { Format.number(it, 1) } ?: "—"
                    info("PV$i", "${value("power")} Вт · ${value("voltage")} В · ${value("current")} А")
                }
            }
        }

        if (snapshot.has("EM.GetStatus")) {
            root.section("Лічильник CT")
            root.card {
                val connected = snapshot.flag("EM.GetStatus", "ct_state")
                info("Стан", if (connected == true) "Підключений" else "Не підключений")
                line("Фаза A", "EM.GetStatus", "a_power", "Вт")
                line("Фаза B", "EM.GetStatus", "b_power", "Вт")
                line("Фаза C", "EM.GetStatus", "c_power", "Вт")
                line("Разом", "EM.GetStatus", "total_power", "Вт")
            }
        }

        root.section("Помилки")
        root.card {
            val found = errors()
            if (!snapshot.has("Err.Get")) info("Коди помилок", "—")
            else if (found.isEmpty()) info("Коди помилок", "Немає", p.accent)
            else found.forEach { info(it.first, it.second, p.danger) }
        }

        root.section("Для досвідчених")
        root.card {
            action("Усі дані станції", "Сирі відповіді API") {
                val all = snapshot.all().entries.joinToString("\n\n") { "${it.key}\n${it.value.toString(2)}" }
                message("Відповіді API", all.ifEmpty { "Даних ще немає." })
            }
            action("Консоль API", "Надіслати власний запит") { consoleForm() }
        }
    }

    appSettings(root)
}

private fun allowed(value: Boolean?) = when (value) {
    null -> "—"
    true -> "Дозволено"
    false -> "Заборонено"
}

private fun MainActivity.appSettings(root: LinearLayout) = with(ui) {
    root.section("Оновлення кожні")
    val intervals = listOf(15, 30, 60, 120)
    root.chips(intervals.map { "$it с" }, intervals.indexOf(prefs.getInt("interval", 30)), 10) {
        prefs.edit().putInt("interval", intervals[it]).apply()
        render()
        refresh()
    }

    root.section("Межа повзунків потужності")
    val limits = listOf(800, 1200, 1500, 2200, 2500)
    root.chips(limits.map { "$it" }, limits.indexOf(powerLimit), 10) {
        prefs.edit().putInt("power_limit", limits[it]).apply()
        render()
    }

    root.section("Застосунок")
    root.card {
        toggle("Темна тема", "", p.dark) {
            prefs.edit().putBoolean("dark", it).apply()
            recreate()
        }
        toggle("Не вимикати екран", "Зручно для настінного планшета", prefs.getBoolean("awake", false)) {
            prefs.edit().putBoolean("awake", it).apply()
            applyKeepScreenOn()
        }
        toggle("Інвертувати AC порт", "Якщо напрямок потоку на схемі показано навпаки", snapshot.invertOngrid) {
            prefs.edit().putBoolean("invert", it).apply()
            snapshot.invertOngrid = it
        }
    }
}

fun MainActivity.connectionForm() = with(ui) {
    form("Адреса станції", "Підключитись") {
        val address = field("IP-адреса", host, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        val number = field("UDP порт", port.toString(), InputType.TYPE_CLASS_NUMBER)
        val submit: () -> Boolean = {
            val ip = address.text.toString().trim()
            val p = number.text.toString().toIntOrNull()?.takeIf { it in 1..65535 }
            if (ip.isEmpty()) address.error = "Введіть IP"
            if (p == null) number.error = "1–65535"
            if (ip.isNotEmpty() && p != null) connect(ip, p)
            ip.isNotEmpty() && p != null
        }
        submit
    }
}

private fun MainActivity.consoleForm() = with(ui) {
    form("Консоль API", "Надіслати") {
        val method = field("Метод", "ES.GetStatus")
        val params = field("Параметри (JSON)", """{"id":0}""")
        val submit: () -> Boolean = {
            val name = method.text.toString().trim()
            val json = try {
                JSONObject(params.text.toString())
            } catch (e: JSONException) {
                params.error = "Некоректний JSON"
                null
            }
            if (json != null && name.isNotEmpty()) {
                if (name.contains(".Get")) query(name, json)
                else command("Власний запит $name", name, json, "Цей запит може змінити налаштування станції.")
            }
            json != null && name.isNotEmpty()
        }
        submit
    }
}
