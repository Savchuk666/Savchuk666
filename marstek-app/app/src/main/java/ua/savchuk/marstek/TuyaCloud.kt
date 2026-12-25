package ua.savchuk.marstek

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** One on/off channel of a Tuya device. */
data class Channel(val code: String, val on: Boolean)

data class TuyaDevice(val id: String, val name: String, val online: Boolean, val channels: List<Channel>)

interface SmartHome {
    fun devices(): List<TuyaDevice>
    fun set(deviceId: String, code: String, on: Boolean)
}

class TuyaException(val code: Int, message: String) : IOException(message)

/** Tuya Cloud OpenAPI for the devices of a linked Tuya Smart account. */
class TuyaCloud(
    private val host: String,
    private val accessId: String,
    private val secret: String,
    private val clock: () -> Long = System::currentTimeMillis,
    private val transport: (method: String, url: String, headers: Map<String, String>, body: String) -> String = ::http,
) : SmartHome {
    private var token = ""
    private var tokenExpires = 0L
    /** Server time minus local time, so a wrong phone clock does not break signing. */
    private var skew = 0L

    @Synchronized
    override fun devices(): List<TuyaDevice> {
        val found = mutableListOf<TuyaDevice>()
        var last = ""
        for (page in 0 until 10) {
            val cursor = if (last.isEmpty()) "" else "last_row_key=$last&"
            val result = request("GET", "/v1.0/iot-01/associated-users/devices?${cursor}size=50")
                as? JSONObject ?: break
            val list = result.optJSONArray("devices") ?: break
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val id = item.getString("id")
                // Ask for the state separately only if the list did not include it.
                val state = item.optJSONArray("status")
                    ?: request("GET", "/v1.0/iot-03/devices/$id/status") as? JSONArray
                found.add(TuyaDevice(id, item.optString("name", id), item.optBoolean("online", true), channels(state)))
            }
            last = result.optString("last_row_key")
            if (!result.optBoolean("has_more") || last.isEmpty()) break
        }
        return found
    }

    @Synchronized
    override fun set(deviceId: String, code: String, on: Boolean) {
        val body = JSONObject().put("commands", JSONArray().put(JSONObject().put("code", code).put("value", on)))
        request("POST", "/v1.0/iot-03/devices/$deviceId/commands", body.toString())
    }

    private fun request(method: String, path: String, body: String = "", retry: Boolean = true): Any? {
        if (path != TOKEN && clock() >= tokenExpires) refreshToken()
        val t = (clock() + skew).toString()
        val auth = if (path == TOKEN) "" else token
        val headers = mutableMapOf(
            "client_id" to accessId,
            "t" to t,
            "sign_method" to "HMAC-SHA256",
            "sign" to sign(secret, accessId, auth, t, method, path, body),
        )
        if (auth.isNotEmpty()) headers["access_token"] = auth
        if (body.isNotEmpty()) headers["Content-Type"] = "application/json"
        val answer = try {
            JSONObject(transport(method, "https://$host$path", headers, body))
        } catch (e: JSONException) {
            throw IOException("Незрозуміла відповідь Tuya")
        }
        if (answer.has("t")) skew = answer.getLong("t") - clock()
        if (answer.optBoolean("success")) return answer.opt("result")
        val code = answer.optInt("code")
        // Expired token or wrong time: both are fixed by trying once more.
        if (retry && (code in STALE_TOKEN || code == 1013)) {
            tokenExpires = 0
            return request(method, path, body, retry = false)
        }
        throw TuyaException(code, explain(code, answer.optString("msg")))
    }

    private fun refreshToken() {
        val result = request("GET", TOKEN) as? JSONObject ?: throw IOException("Tuya не видала токен")
        token = result.getString("access_token")
        tokenExpires = clock() + (result.optLong("expire_time", 3600) - 60) * 1000
    }

    companion object {
        val REGIONS = listOf(
            "Центральна Європа" to "openapi.tuyaeu.com",
            "Західна Європа" to "openapi-weaz.tuyaeu.com",
            "Америка (захід)" to "openapi.tuyaus.com",
            "Америка (схід)" to "openapi-ueaz.tuyaus.com",
            "Китай" to "openapi.tuyacn.com",
            "Індія" to "openapi.tuyain.com",
            "Сінгапур" to "openapi-sg.iotbing.com",
        )
        private const val TOKEN = "/v1.0/token?grant_type=1"
        private val STALE_TOKEN = setOf(1010, 1011, 1012, 1400)
        private val SWITCH = Regex("switch(_\\d+|_led|_usb\\d+)?")

        fun channels(status: JSONArray?): List<Channel> = (0 until (status?.length() ?: 0)).mapNotNull {
            val item = status!!.getJSONObject(it)
            val value = item.opt("value")
            if (value is Boolean && SWITCH.matches(item.optString("code"))) Channel(item.getString("code"), value)
            else null
        }

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

        /** The query in `path` must already be sorted by key. */
        fun sign(
            secret: String, accessId: String, token: String, t: String,
            method: String, path: String, body: String,
        ): String {
            val hash = hex(MessageDigest.getInstance("SHA-256").digest(body.toByteArray()))
            val text = accessId + token + t + "$method\n$hash\n\n$path"
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(), "HmacSHA256"))
            return hex(mac.doFinal(text.toByteArray())).uppercase()
        }

        private fun explain(code: Int, message: String) = when (code) {
            1001, 1004, 1005 -> "Перевірте Access ID, Access Secret і регіон ($message)"
            1106 -> "Немає доступу: чи прив'язаний акаунт Tuya Smart до проєкту і чи той регіон?"
            28841004, 28841104 -> "Вичерпано місячну квоту Tuya"
            28841001, 28841101, 28841105, 28841106 -> "У проєкті Tuya не підключено API «IoT Core» (або минув пробний період)"
            2001 -> "Пристрій не в мережі"
            else -> "Tuya $code: $message"
        }

        private fun http(method: String, url: String, headers: Map<String, String>, body: String): String {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
                if (body.isNotEmpty()) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toByteArray()) }
                }
                val stream = if (connection.responseCode < 400) connection.inputStream else connection.errorStream
                return stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            } finally {
                connection.disconnect()
            }
        }
    }
}

/** Pretend devices for demo mode. */
object DemoHome : SmartHome {
    private val state = linkedMapOf("boiler" to false, "heater" to false, "lamp" to true)
    private val names = mapOf("boiler" to "Бойлер", "heater" to "Обігрівач", "lamp" to "Лампа у вітальні")

    override fun devices() = state.map { TuyaDevice(it.key, names.getValue(it.key), true, listOf(Channel("switch_1", it.value))) }

    override fun set(deviceId: String, code: String, on: Boolean) {
        state[deviceId] = on
    }
}
