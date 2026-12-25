package ua.savchuk.marstek

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Reads the station once a minute and applies the rules, even with the app closed. */
class AutomationService : Service() {
    private val worker = Executors.newSingleThreadScheduledExecutor()
    private val automation by lazy { Automation(saved = Home.prefs(this).getString("rule_state", "").orEmpty()) }
    private val demoStation = DemoStation()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Автоматизація", NotificationManager.IMPORTANCE_LOW),
        )
        val notification = notification("Запуск…")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } else {
            startForeground(ID, notification)
        }
        // Without these the phone sleeps and stops talking to the station.
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "marstek:automation").apply { acquire() }
        @Suppress("DEPRECATION")
        wifiLock = (applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "marstek:automation").apply { acquire() }
        worker.scheduleWithFixedDelay(::tick, 2, PERIOD_SECONDS, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY

    override fun onDestroy() {
        worker.shutdownNow()
        wakeLock?.release()
        wifiLock?.release()
        super.onDestroy()
    }

    private fun tick() {
        // An exception escaping here would silently cancel every later run.
        try {
            val prefs = Home.prefs(this)
            val demo = prefs.getBoolean("demo", false)
            val host = prefs.getString("host", "").orEmpty()
            if (!demo && host.isEmpty()) return show("Станція не вибрана")
            val station: Station =
                if (demo) demoStation
                else MarstekClient(host, prefs.getInt("port", MarstekClient.DEFAULT_PORT))
            val snapshot = Snapshot()
            var error: String? = null
            for (method in listOf("Bat.GetStatus", "ES.GetStatus", "EM.GetStatus")) {
                try {
                    snapshot.put(method, station.call(method))
                } catch (e: IOException) {
                    error = e.message
                }
                if (!demo) Thread.sleep(600)
            }
            // Never switch anything on outdated data.
            if (snapshot.all().isEmpty()) return show("Немає зв'язку зі станцією: $error")

            val now = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date())
            val reading = Reading(snapshot.soc, snapshot.solar, snapshot.meter, now)
            var failure: String? = null
            val home = Home.smartHome(prefs) ?: return show("Tuya не налаштована")
            automation.run(Home.rules(prefs), reading, System.currentTimeMillis()) { rule, on ->
                val what = "${rule.deviceName}: ${if (on) "увімкнено" else "вимкнено"}"
                try {
                    home.set(rule.deviceId, rule.code, on)
                    Home.note(prefs, "$what (${rule.describe()})")
                    true
                } catch (e: IOException) {
                    failure = "${rule.deviceName}: ${e.message}"
                    Home.note(prefs, "Помилка. $failure")
                    false
                }
            }
            prefs.edit().putString("rule_state", automation.save()).apply()
            show(failure ?: "Заряд ${reading.soc?.toInt() ?: "?"} % · перевірено о $now")
        } catch (e: InterruptedException) {
            return
        } catch (e: RuntimeException) {
            show("Помилка: ${e.message}")
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_home)
            .setContentTitle("Автоматизація Marstek").setContentText(text)
            .setContentIntent(open).setOnlyAlertOnce(true).setOngoing(true).build()
    }

    private fun show(text: String) {
        getSystemService(NotificationManager::class.java).notify(ID, notification(text))
    }

    companion object {
        private const val CHANNEL = "automation"
        private const val ID = 1
        private const val PERIOD_SECONDS = 60L

        /** Start or stop according to the saved switch. */
        fun sync(context: Context) {
            val intent = Intent(context, AutomationService::class.java)
            if (Home.prefs(context).getBoolean("automation", false)) context.startForegroundService(intent)
            else context.stopService(intent)
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) AutomationService.sync(context)
    }
}
