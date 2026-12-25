package ua.savchuk.marstek

import android.content.Context
import android.content.SharedPreferences
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tuya account, rules and the action log, shared by the screen and the service. */
object Home {
    private var cloud: TuyaCloud? = null
    private var cloudKey = ""

    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("station", Context.MODE_PRIVATE)

    fun configured(prefs: SharedPreferences) = prefs.getBoolean("demo", false) || prefs.contains("tuya_secret")

    /** One client per account, so that the access token is reused. */
    @Synchronized
    fun smartHome(prefs: SharedPreferences): SmartHome? {
        if (prefs.getBoolean("demo", false)) return DemoHome
        val id = prefs.getString("tuya_id", null) ?: return null
        val secret = Secrets.get(prefs, "tuya_secret") ?: return null
        val host = prefs.getString("tuya_host", null) ?: return null
        val key = "$host|$id|$secret"
        if (key != cloudKey) {
            cloud = TuyaCloud(host, id, secret)
            cloudKey = key
        }
        return cloud
    }

    fun rules(prefs: SharedPreferences) = Rule.list(prefs.getString("rules", "").orEmpty())

    fun save(prefs: SharedPreferences, rules: List<Rule>) {
        prefs.edit().putString("rules", Rule.text(rules)).apply()
    }

    fun log(prefs: SharedPreferences) = prefs.getString("log", "").orEmpty().lines().filter { it.isNotEmpty() }

    @Synchronized
    fun note(prefs: SharedPreferences, message: String) {
        val time = SimpleDateFormat("dd.MM HH:mm", Locale.ROOT).format(Date())
        val lines = (listOf("$time  $message") + log(prefs)).take(30)
        prefs.edit().putString("log", lines.joinToString("\n")).apply()
    }
}
