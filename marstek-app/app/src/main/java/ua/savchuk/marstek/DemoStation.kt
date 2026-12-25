package ua.savchuk.marstek

import org.json.JSONObject
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** Simulated Venus station, so the app can be explored without hardware. */
class DemoStation(private val now: () -> Calendar = Calendar::getInstance) : Station {
    private var mode = "Auto"
    private val slots = sortedMapOf<Int, String>()
    private var dod = 88
    private var led = 1
    private var bleAdv = 1
    private var maxCharge = 2500
    private var version = 0

    private fun hour(): Double = now().let {
        it.get(Calendar.HOUR_OF_DAY) + it.get(Calendar.MINUTE) / 60.0
    }

    override fun call(method: String, params: JSONObject): JSONObject {
        val h = hour()
        val pv = (max(0.0, sin((h - 7) / 11 * PI)) * 1450).toInt()
        val house = 260 + (sin(h * 2.1) * 90).toInt() + if (h in 18.0..22.0) 520 else 0
        val soc = (58 + 34 * sin((h - 9) / 24 * 2 * PI)).toInt().coerceIn(8, 100)
        val output = if (pv > house) house else (house * 0.85).toInt()
        val battery = pv - output
        val r = JSONObject().put("id", 0)
        fun fill(vararg pairs: Pair<String, Any>) = r.apply { pairs.forEach { put(it.first, it.second) } }
        return when (method) {
            "Marstek.GetDevice" -> fill(
                "device" to "VenusE (демо)", "ver" to 154, "ble_mac" to "0123456789ab",
                "wifi_mac" to "ab9876543210", "wifi_name" to "Home", "ip" to "192.168.1.50",
            )
            "ES.GetStatus" -> fill(
                "bat_soc" to soc, "bat_cap" to 5120, "bat_power" to battery, "pv_power" to pv,
                "ongrid_power" to output, "offgrid_power" to 45, "total_pv_energy" to 184250,
                "total_grid_output_energy" to 1523400, "total_grid_input_energy" to 1804500,
                "total_load_energy" to 96300,
            )
            "ES.GetMode" -> fill("mode" to mode, "bat_soc" to soc, "ongrid_power" to output, "offgrid_power" to 45)
                .apply {
                    if (mode == "Manual") put("manual_cfg", slots.values.joinToString(" "))
                }
            "Bat.GetStatus" -> fill(
                "soc" to soc, "charg_flag" to true, "dischrg_flag" to true, "bat_temp" to 26,
                "bat_capacity" to 5120 * soc / 100, "rated_capacity" to 5120, "bat_soh" to 99,
                "bat_total_input_energy" to 18420, "bat_total_output_energy" to 16110,
                "backup_input_energy" to 3200, "backup_output_energy" to 12800,
            )
            "PV.GetStatus" -> r.apply {
                for (i in 1..4) {
                    val share = pv * (if (i < 3) 3 else 2) / 10
                    put("pv${i}_power", share)
                    put("pv${i}_voltage", if (share > 0) 36.5 + i else 0.0)
                    put("pv${i}_current", Math.round(share / (36.5 + i) * 10) / 10.0)
                    put("pv${i}_state", if (share > 0) 1 else 0)
                }
            }
            "EM.GetStatus" -> (house - output).let { grid ->
                fill(
                    "ct_state" to 1, "a_power" to grid / 2, "b_power" to grid / 3,
                    "c_power" to grid - grid / 2 - grid / 3, "total_power" to grid,
                    "input_energy" to 24500, "output_energy" to 9800,
                )
            }
            "Wifi.GetStatus" -> fill(
                "ssid" to "Home", "rssi" to -54, "sta_ip" to "192.168.1.50", "sta_gate" to "192.168.1.1",
                "sta_mask" to "255.255.255.0", "sta_dns" to "192.168.1.1", "wifi_mac" to "ab9876543210",
            )
            "BLE.GetStatus" -> fill("state" to "disconnect", "ble_mac" to "0123456789ab")
            "Sys.GetInfo" -> fill(
                "dod" to dod, "ble_state" to 0, "ble_adv_en" to bleAdv, "led_state" to led,
                "ems_app_ver" to 154, "boot_ver" to 12, "set_ver" to version, "bms_ver" to 215,
                "inv_ver" to 109, "max_charge_power" to maxCharge,
            )
            "Energy.GetData" -> fill(
                "day_charge" to 412, "day_discharge" to 356, "mon_charge" to 9120,
                "mon_discharge" to 8040, "total_charge" to 184200, "total_discharge" to 161100,
            )
            "Err.Get" -> fill("EMS_ERR" to "0x0", "BMS_ERR" to "0x0", "INV_ERR" to "0x0", "MPPT_ERR" to "0x0")
            "Time.Get" -> now().let {
                fill(
                    "year" to it.get(Calendar.YEAR), "month" to it.get(Calendar.MONTH) + 1,
                    "day" to it.get(Calendar.DAY_OF_MONTH), "hour" to it.get(Calendar.HOUR_OF_DAY),
                    "minute" to it.get(Calendar.MINUTE), "second" to it.get(Calendar.SECOND),
                )
            }
            else -> {
                write(method, params)
                fill("set_result" to true)
            }
        }
    }

    private fun write(method: String, params: JSONObject) {
        when (method) {
            "ES.SetMode" -> {
                val config = params.getJSONObject("config")
                mode = config.getString("mode")
                config.optJSONObject("manual_cfg")?.let {
                    val time = it.getString("start_time").replace(':', '|') + "|" +
                        it.getString("end_time").replace(':', '|')
                    val n = it.getInt("time_num")
                    slots[n] = "tim_$n:$time|${it.getInt("week_set")}|${it.getInt("power")}|${it.getInt("enable")}"
                }
            }
            "DOD.SET" -> dod = params.getInt("value")
            "Led.Ctrl" -> led = params.getInt("state")
            "Ble.Adv" -> bleAdv = params.getInt("enable")
            "Set.MaxChargePower" -> maxCharge = params.getInt("power")
            "Set.Ver" -> version = params.getInt("version")
        }
    }
}
