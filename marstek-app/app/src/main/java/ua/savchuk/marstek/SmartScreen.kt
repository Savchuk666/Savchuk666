package ua.savchuk.marstek

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.widget.CheckBox
import android.widget.LinearLayout

fun MainActivity.smart(root: LinearLayout) = with(ui) {
    if (!Home.configured(prefs)) {
        root.card(14) {
            add(text("Розумний дім Tuya", 22f, p.text, true))
            add(text(SETUP, 14f, p.muted), 8)
            add(button("Ввести ключі Tuya", primary = true) { accountForm() }, 16)
        }
        return@with
    }

    root.section("Автоматизація")
    root.card {
        toggle("Виконувати правила", "Працює у фоні, перевіряє станцію щохвилини",
            prefs.getBoolean("automation", false)) { setAutomation(it) }
        action("Не присипляти застосунок", "Вимкніть економію батареї для Marstek, інакше правила зупинятимуться") {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e: ActivityNotFoundException) {
                message("Налаштування", "Відкрийте налаштування батареї телефону вручну.")
            }
        }
    }

    root.section("Пристрої")
    root.card {
        val list = tuyaDevices
        if (tuyaError != null) add(text(tuyaError!!, 14f, p.danger))
        if (list == null) add(text(if (tuyaLoading) "Завантаження…" else "Список ще не завантажено.", 14f, p.muted))
        else if (list.isEmpty()) add(text("Пристроїв не знайдено.", 14f, p.muted))
        list?.forEach { device ->
            val note = if (device.online) "" else "не в мережі"
            if (device.channels.isEmpty()) info(device.name, "немає перемикача", p.muted)
            device.channels.forEach { channel ->
                val name = device.name + if (device.channels.size > 1) " · ${channel.code}" else ""
                toggle(name, note, channel.on) { switchDevice(device, channel.code, it) }
            }
        }
        add(button("Оновити список") { loadDevices() }, 10)
    }

    root.section("Правила")
    root.card {
        val rules = Home.rules(prefs)
        if (rules.isEmpty()) add(text("Наприклад: заряд вище 90 % — увімкнути бойлер.", 14f, p.muted))
        for (rule in rules) {
            action(rule.deviceName + if (rule.enabled) "" else "  (вимк.)", rule.describe(),
                if (rule.enabled) p.text else p.muted) { ruleMenu(rule) }
        }
        add(button("Додати правило", primary = true) { newRule() }, 10)
    }

    val log = Home.log(prefs)
    if (log.isNotEmpty()) {
        root.section("Журнал")
        root.card { log.take(10).forEach { add(text(it, 12f, p.muted), 3) } }
    }

    if (!demo) {
        root.section("Обліковий запис")
        root.card {
            action("Ключі Tuya", prefs.getString("tuya_id", "").orEmpty()) { accountForm() }
            action("Відключити Tuya", "Видалити ключі з телефону", p.danger) {
                confirm("Відключити Tuya?", "Ключі буде видалено, автоматизацію зупинено.", "Відключити") {
                    prefs.edit().remove("tuya_id").remove("tuya_secret").remove("tuya_host").apply()
                    setAutomation(false)
                    tuyaDevices = null
                    render()
                }
            }
        }
    }
}

private fun MainActivity.setAutomation(on: Boolean) {
    prefs.edit().putBoolean("automation", on).apply()
    if (on && Build.VERSION.SDK_INT >= 33 &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
    }
    AutomationService.sync(this)
}

private fun MainActivity.switchDevice(device: TuyaDevice, code: String, on: Boolean) {
    tuyaTask({ home ->
        home.set(device.id, code, on)
        Home.note(prefs, "${device.name}: ${if (on) "увімкнено" else "вимкнено"} вручну")
    }) {
        // Show the new state without spending quota on another list request.
        tuyaDevices = tuyaDevices?.map { d ->
            if (d.id != device.id) d
            else d.copy(channels = d.channels.map { if (it.code == code) it.copy(on = on) else it })
        }
    }
}

private fun MainActivity.accountForm() = with(ui) {
    form("Ключі Tuya", "Зберегти") {
        val id = field("Access ID / Client ID", prefs.getString("tuya_id", "").orEmpty())
        val secret = field("Access Secret / Client Secret", "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        add(text("Дата-центр проєкту", 12f, p.muted), 10)
        var region = TuyaCloud.REGIONS.indexOfFirst { it.second == prefs.getString("tuya_host", null) }.coerceAtLeast(0)
        val choice = button(TuyaCloud.REGIONS[region].first) {}
        choice.setOnClickListener {
            choose("Дата-центр", TuyaCloud.REGIONS.map { it.first }) {
                region = it
                choice.text = TuyaCloud.REGIONS[it].first
            }
        }
        add(choice, 4)
        val submit: () -> Boolean = {
            val key = id.text.toString().trim()
            val value = secret.text.toString().trim()
            if (key.isEmpty()) id.error = "Обов'язково"
            if (value.isEmpty()) secret.error = "Обов'язково"
            val valid = key.isNotEmpty() && value.isNotEmpty()
            if (valid) {
                Secrets.put(prefs, "tuya_secret", value)
                prefs.edit().putString("tuya_id", key)
                    .putString("tuya_host", TuyaCloud.REGIONS[region].second).apply()
                tuyaDevices = null
                loadDevices()
            }
            valid
        }
        submit
    }
}

private fun MainActivity.ruleMenu(rule: Rule) = with(ui) {
    val toggle = if (rule.enabled) "Вимкнути правило" else "Увімкнути правило"
    choose(rule.deviceName, listOf("Змінити", toggle, "Видалити")) {
        val rules = Home.rules(prefs)
        when (it) {
            0 -> ruleForm(rule)
            1 -> saveRules(rules.map { r -> if (r.id == rule.id) r.copy(enabled = !r.enabled) else r })
            else -> saveRules(rules.filter { r -> r.id != rule.id })
        }
    }
}

private fun MainActivity.saveRules(rules: List<Rule>) {
    Home.save(prefs, rules)
    render()
}

private fun MainActivity.newRule() = with(ui) {
    val choices = tuyaDevices.orEmpty().flatMap { device -> device.channels.map { device to it.code } }
    if (choices.isEmpty()) {
        message("Немає пристроїв", "Спочатку завантажте список пристроїв із перемикачами.")
        return@with
    }
    choose("Який пристрій?", choices.map { (d, code) -> d.name + if (d.channels.size > 1) " · $code" else "" }) { i ->
        val (device, code) = choices[i]
        choose("Коли спрацювати?", Trigger.values().map { it.title }) { t ->
            val trigger = Trigger.values()[t]
            val threshold = when (trigger) {
                Trigger.SOC_ABOVE -> 90
                Trigger.SOC_BELOW -> 30
                else -> 500
            }
            ruleForm(Rule(System.currentTimeMillis(), device.id, device.name, code, trigger, threshold,
                turnOn = trigger != Trigger.SOC_BELOW))
        }
    }
}

private fun MainActivity.ruleForm(rule: Rule) = with(ui) {
    form("${rule.deviceName}: ${rule.trigger.title}", "Зберегти") {
        val percent = rule.trigger.unit == "%"
        var from = rule.from
        var to = rule.to
        var start: android.widget.EditText? = null
        var end: android.widget.EditText? = null
        var threshold = { rule.threshold }
        var load = { rule.loadWatts }
        if (rule.trigger == Trigger.TIME) {
            start = field("З (ГГ:ХХ)", from, InputType.TYPE_CLASS_DATETIME)
            end = field("До (ГГ:ХХ)", to, InputType.TYPE_CLASS_DATETIME)
        } else {
            threshold = slider("Поріг", if (percent) 5 else 50, if (percent) 100 else 3000, rule.threshold,
                if (percent) 5 else 50) { "$it ${rule.trigger.unit}" }
        }
        if (rule.trigger == Trigger.EXPORT_ABOVE) {
            add(text("Вкажіть потужність приладу, інакше після увімкнення надлишок зникне і прилад вимкнеться.",
                12f, p.muted), 8)
            load = slider("Потужність приладу", 0, 3500, rule.loadWatts.takeIf { it > 0 } ?: 1000, 50) { "$it Вт" }
        }
        fun check(title: String, value: Boolean) = CheckBox(this@ruleForm).apply {
            text = title
            setTextColor(p.text)
            isChecked = value
        }.also { add(it, 8) }
        val on = check("Увімкнути пристрій (без позначки — вимкнути)", rule.turnOn)
        val revert = check("Повернути назад, коли умова мине", rule.revert)
        val submit: () -> Boolean = {
            start?.let { from = it.text.toString().trim() }
            end?.let { to = it.text.toString().trim() }
            var valid = true
            if (rule.trigger == Trigger.TIME) {
                if (!Modes.isTime(from)) start?.error = "формат 23:00"
                if (!Modes.isTime(to) || to == from) end?.error = "формат 07:00"
                valid = Modes.isTime(from) && Modes.isTime(to) && from != to
            }
            if (valid) {
                val saved = rule.copy(threshold = threshold(), from = from, to = to, turnOn = on.isChecked,
                    revert = revert.isChecked, loadWatts = load())
                saveRules(Home.rules(prefs).filter { it.id != rule.id } + saved)
            }
            valid
        }
        submit
    }
}

private const val SETUP = "Один раз потрібен безкоштовний проєкт на iot.tuya.com:\n" +
    "1. Cloud → Create Cloud Project (Smart Home, дата-центр свого регіону; для України зазвичай " +
    "Central Europe).\n" +
    "2. Переконайтеся, що підключено API «IoT Core».\n" +
    "3. Devices → Link App Account → відскануйте QR-код застосунком Tuya Smart.\n" +
    "4. З вкладки Overview перенесіть сюди Access ID та Access Secret.\n\n" +
    "Або увімкніть демо-режим на вкладці «Пристрій»."
