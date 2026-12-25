package ua.savchuk.marstek

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.NetworkInterface
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity() {
    lateinit var ui: Ui
    val snapshot = Snapshot()
    lateinit var history: History
    val prefs: SharedPreferences by lazy { getSharedPreferences("station", Context.MODE_PRIVATE) }

    var online = false
    var statusLine = "Не підключено"
    var updatedAt: String? = null
    var chartHours = 24

    /** One thread: the station gets a single request at a time. */
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val refreshLater = Runnable { refresh() }
    @Volatile private var visible = false
    @Volatile private var generation = 0
    private var refreshing = false
    private var cycle = 0
    private var tab = 0
    private val unsupported = mutableSetOf<String>()
    private var demoStation: DemoStation? = null

    var tuyaDevices: List<TuyaDevice>? = null
    var tuyaError: String? = null
    var tuyaLoading = false
    /** Cloud calls get their own thread, so they never delay the station. */
    private val cloud = Executors.newSingleThreadExecutor()

    private lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var nav: LinearLayout

    val demo get() = prefs.getBoolean("demo", false)
    val host get() = prefs.getString("host", "").orEmpty()
    val port get() = prefs.getInt("port", MarstekClient.DEFAULT_PORT)
    val configured get() = demo || host.isNotEmpty()
    val powerLimit get() = prefs.getInt("power_limit", 2500)
    private val interval get() = prefs.getInt("interval", 30) * 1000L

    override fun onCreate(savedInstanceState: Bundle?) {
        val dark = prefs.getBoolean("dark", true)
        setTheme(if (dark) R.style.AppTheme else R.style.AppTheme_Light)
        super.onCreate(savedInstanceState)
        ui = Ui(this, Palette(dark))
        window.setBackgroundDrawable(ColorDrawable(ui.p.bg))
        tab = savedInstanceState?.getInt("tab") ?: 0
        applyKeepScreenOn()
        loadHistory()
        snapshot.invertOngrid = prefs.getBoolean("invert", false)
        buildShell()
        render()
        AutomationService.sync(this)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    override fun onResume() {
        super.onResume()
        visible = true
        cycle = 0
        refresh()
    }

    override fun onPause() {
        visible = false
        main.removeCallbacks(refreshLater)
        super.onPause()
    }

    override fun onDestroy() {
        generation++
        io.shutdownNow()
        cloud.shutdownNow()
        super.onDestroy()
    }

    fun applyKeepScreenOn() {
        if (prefs.getBoolean("awake", false)) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun loadHistory() {
        history = History(File(filesDir, if (demo) "history-demo.csv" else "history.csv"))
        if (demo && history.size < 10) seedDemoHistory()
    }

    private fun seedDemoHistory() {
        val now = System.currentTimeMillis()
        for (minutes in 24 * 60 downTo 3 step 3) {
            val time = now - minutes * 60_000L
            val station = DemoStation { Calendar.getInstance().apply { timeInMillis = time } }
            val past = Snapshot()
            for (method in listOf("ES.GetStatus", "Bat.GetStatus", "EM.GetStatus")) {
                past.put(method, station.call(method))
            }
            history.add(past, time)
        }
    }

    // ---- Connection ----

    private fun station(): Station =
        if (demo) demoStation ?: DemoStation().also { demoStation = it } else MarstekClient(host, port)

    /** Forget everything about the previous station and start reading the current one. */
    fun reconnect() {
        generation++
        refreshing = false
        cycle = 0
        online = false
        updatedAt = null
        unsupported.clear()
        snapshot.clear()
        demoStation = null
        tuyaDevices = null
        tuyaError = null
        loadHistory()
        statusLine = if (configured) "Підключення…" else "Не підключено"
        render()
        refresh()
    }

    fun connect(newHost: String, newPort: Int) {
        prefs.edit().putString("host", newHost).putInt("port", newPort).putBoolean("demo", false).apply()
        reconnect()
    }

    fun refresh(full: Boolean = false) {
        main.removeCallbacks(refreshLater)
        if (full) cycle = 0
        if (refreshing || !configured || !visible) return
        refreshing = true
        val mine = generation
        val client = station()
        val pause = if (demo) 0L else REQUEST_GAP_MS
        // Rarely changing data is read on every tenth cycle only.
        val methods = if (cycle % 10 == 0) FAST + SLOW else FAST
        val skip = unsupported.toSet()
        cycle++
        io.execute {
            val fresh = Snapshot()
            var answered = 0
            var failure: String? = null
            for (method in methods) {
                if (!visible || mine != generation) break
                if (method in skip) continue
                try {
                    val params = if (method == "Marstek.GetDevice") JSONObject().put("ble_mac", "0")
                    else JSONObject().put("id", 0)
                    val result = client.call(method, params)
                    answered++
                    fresh.put(method, result)
                    main.post { if (mine == generation) snapshot.put(method, result) }
                } catch (e: MarstekException) {
                    if (e.unsupported) main.post { unsupported.add(method) }
                    else failure = "$method: ${e.message}"
                } catch (e: IOException) {
                    failure = e.message
                    if (answered == 0) break // Station is offline; do not try the rest.
                }
                try {
                    Thread.sleep(pause)
                } catch (e: InterruptedException) {
                    return@execute
                }
            }
            main.post {
                if (mine != generation) return@post
                refreshing = false
                online = answered > 0
                if (fresh.has("ES.GetStatus") || fresh.has("Bat.GetStatus")) {
                    fresh.invertOngrid = snapshot.invertOngrid
                    history.add(fresh)
                }
                if (online) updatedAt = SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date())
                statusLine = when {
                    !online && failure != null -> "Немає зв'язку: $failure"
                    !online -> "Немає зв'язку"
                    demo -> "Демо-режим · $updatedAt"
                    else -> "Онлайн · $updatedAt"
                }
                render()
                if (visible) main.postDelayed(refreshLater, interval)
            }
        }
    }

    fun discover() {
        val progress = ui.message("Пошук", "Шукаю станції в мережі, це займе кілька секунд. Список з'явиться автоматично.")
        val client = MarstekClient(port = port)
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        io.execute {
            val lock = wifi.createMulticastLock("marstek").apply { acquire() }
            val result = runCatching { client.discover(broadcastAddresses()) }
            lock.release()
            main.post {
                if (isDestroyed) return@post
                progress.dismiss()
                val devices = result.getOrDefault(emptyList())
                if (devices.isEmpty()) {
                    ui.message(
                        "Нічого не знайдено",
                        "Перевірте, що телефон у тій самій Wi-Fi мережі, а Open API увімкнено в застосунку " +
                            "Marstek. Також можна ввести IP вручну.",
                    )
                } else {
                    ui.choose("Знайдені станції", devices.map { "${it.model} · v${it.firmware} · ${it.ip}" }) {
                        connect(devices[it].ip, port)
                    }
                }
            }
        }
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val local = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.interfaceAddresses }
            .mapNotNull { it.broadcast }
        return (local + InetAddress.getByName("255.255.255.255")).distinct()
    }

    // ---- Commands ----

    /** Ask for confirmation, send a writing request and report the outcome. */
    fun command(title: String, method: String, params: JSONObject, warning: String = "", done: () -> Unit = {}) {
        if (!configured) {
            ui.message("Немає станції", "Спочатку підключіться до станції або увімкніть демо-режим.")
            return
        }
        val target = if (demo) "демо-станція" else host
        val text = "$title\nСтанція: $target" + if (warning.isEmpty()) "" else "\n\n$warning"
        ui.confirm("Підтвердіть команду", text) { send(title, listOf(method to params), done) }
    }

    /** Send several writes in order and stop at the first failure. */
    fun send(title: String, requests: List<Pair<String, JSONObject>>, done: () -> Unit = {}) {
        val client = station()
        val mine = generation
        val pause = if (demo) 0L else REQUEST_GAP_MS
        io.execute {
            val error = try {
                for ((method, params) in requests) {
                    val result = client.call(method, params)
                    if (result.has("set_result") && !result.optBoolean("set_result")) {
                        throw IOException("станція відхилила $method")
                    }
                    Thread.sleep(pause)
                }
                null
            } catch (e: MarstekException) {
                if (e.unsupported) "Ваша модель або прошивка не підтримує цю команду." else e.message
            } catch (e: IOException) {
                e.message
            } catch (e: InterruptedException) {
                return@execute
            }
            main.post {
                if (isDestroyed || mine != generation) return@post
                if (error == null) {
                    done()
                    ui.message("Виконано", title)
                } else {
                    ui.message("Не вдалося", "$title\n\n$error")
                }
                refresh(full = true)
            }
        }
    }

    /** Free-form request for the console on the device screen. */
    fun query(method: String, params: JSONObject) {
        val client = station()
        io.execute {
            val text = try {
                client.call(method, params).toString(2)
            } catch (e: IOException) {
                "Помилка: ${e.message}"
            }
            main.post { if (!isDestroyed) ui.message(method, text) }
        }
    }

    // ---- Smart home ----

    fun tuyaTask(work: (SmartHome) -> Unit, done: () -> Unit) {
        cloud.execute {
            val error = try {
                work(Home.smartHome(prefs) ?: throw IOException("Ключі Tuya не прочитано, введіть їх ще раз"))
                null
            } catch (e: IOException) {
                e.message
            } catch (e: org.json.JSONException) {
                "Неочікувана відповідь Tuya"
            }
            main.post {
                if (isDestroyed) return@post
                tuyaError = error
                tuyaLoading = false
                if (error == null) done()
                render()
            }
        }
    }

    fun loadDevices() {
        tuyaLoading = true
        tuyaError = null
        render()
        var list: List<TuyaDevice> = emptyList()
        tuyaTask({ list = it.devices() }) { tuyaDevices = list }
    }

    // ---- Export ----

    fun exportCsv() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/csv").putExtra(Intent.EXTRA_TITLE, "marstek-history.csv")
        startActivityForResult(intent, EXPORT)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (requestCode != EXPORT || resultCode != RESULT_OK) return
        try {
            contentResolver.openOutputStream(uri)?.use { it.write(history.csv().toByteArray()) }
            ui.message("Готово", "Історію збережено.")
        } catch (e: IOException) {
            ui.message("Не вдалося зберегти", e.message.orEmpty())
        }
    }

    // ---- Shell ----

    private fun buildShell() {
        val root = ui.column().apply {
            fitsSystemWindows = true
            setBackgroundColor(ui.p.bg)
        }
        content = ui.column().apply { setPadding(ui.dp(16), ui.dp(8), ui.dp(16), ui.dp(24)) }
        scroll = ScrollView(this).apply { addView(content) }
        nav = ui.row().apply {
            setBackgroundColor(ui.p.card)
            setPadding(0, ui.dp(6), 0, ui.dp(6))
        }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(nav, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(root)
    }

    fun openTab(index: Int) {
        tab = index
        scroll.scrollTo(0, 0)
        render()
        // The list is fetched once per visit of the app, to save the Tuya quota.
        if (index == SMART && tuyaDevices == null && Home.configured(prefs)) loadDevices()
    }

    fun render() {
        content.removeAllViews()
        header()
        when (tab) {
            0 -> overview(content)
            1 -> analytics(content)
            2 -> control(content)
            SMART -> smart(content)
            else -> device(content)
        }
        renderNav()
    }

    private fun header() = with(ui) {
        val line = row()
        val titles = column()
        val name = snapshot.text("Marstek.GetDevice", "device") ?: "Marstek"
        titles.add(text(name, 24f, p.text, true))
        val dot = if (online) p.accent else if (configured) p.danger else p.muted
        titles.add(text("●  $statusLine", 12f, dot), 2)
        line.addView(titles, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (configured) {
            line.addView(button("⟳") { refresh(full = true) }.apply { contentDescription = "Оновити" },
                LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        content.addView(line)
    }

    private fun renderNav() {
        nav.removeAllViews()
        val items = listOf(
            "Огляд" to R.drawable.ic_home, "Аналітика" to R.drawable.ic_chart,
            "Керування" to R.drawable.ic_control, "Дім" to R.drawable.ic_smart,
            "Пристрій" to R.drawable.ic_device,
        )
        items.forEachIndexed { i, (title, icon) ->
            val color = if (i == tab) ui.p.accent else ui.p.muted
            val item = ui.column().apply {
                gravity = Gravity.CENTER
                minimumHeight = ui.dp(52)
                isClickable = true
                isFocusable = true
                isSelected = i == tab
                contentDescription = title
                setOnClickListener { openTab(i) }
                addView(ImageView(context).apply {
                    setImageResource(icon)
                    imageTintList = ColorStateList.valueOf(color)
                }, LinearLayout.LayoutParams(ui.dp(24), ui.dp(24)))
                addView(ui.text(title, 11f, color, i == tab).apply { gravity = Gravity.CENTER })
            }
            nav.addView(item, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
    }

    private companion object {
        const val SMART = 3
        val FAST = listOf("ES.GetStatus", "ES.GetMode", "Bat.GetStatus", "EM.GetStatus", "PV.GetStatus")
        val SLOW = listOf(
            "Marstek.GetDevice", "Sys.GetInfo", "Energy.GetData", "Wifi.GetStatus",
            "BLE.GetStatus", "Err.Get", "Time.Get",
        )
        const val REQUEST_GAP_MS = 600L
        const val EXPORT = 1
    }
}
