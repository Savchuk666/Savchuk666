package ua.savchuk.marstek

import java.io.File

/** One stored reading; missing values are NaN. */
class Sample(val time: Long, val values: FloatArray) {
    fun line() = "$time," + values.joinToString(",")

    companion object {
        val COLUMNS = listOf("soc", "battery_w", "solar_w", "output_w", "meter_w", "temp_c")
        const val SOC = 0
        const val BATTERY = 1
        const val SOLAR = 2
        const val OUTPUT = 3
        const val METER = 4
        const val TEMP = 5

        fun parse(line: String): Sample? {
            val parts = line.split(',')
            if (parts.size != COLUMNS.size + 1) return null
            val time = parts[0].toLongOrNull() ?: return null
            return Sample(time, FloatArray(COLUMNS.size) { parts[it + 1].toFloatOrNull() ?: Float.NaN })
        }
    }
}

/** Readings collected while the app is open, kept for a week. */
class History(private val file: File) {
    private val samples = ArrayList<Sample>()

    init {
        val from = System.currentTimeMillis() - KEEP_MS
        if (file.exists()) {
            file.forEachLine { line -> Sample.parse(line)?.takeIf { it.time >= from }?.let(samples::add) }
            file.writeText(samples.joinToString("") { it.line() + "\n" })
        }
    }

    fun add(snapshot: Snapshot, time: Long = System.currentTimeMillis()) {
        fun f(value: Double?) = value?.toFloat() ?: Float.NaN
        val sample = Sample(
            time,
            floatArrayOf(
                f(snapshot.soc), f(snapshot.batteryFlow), f(snapshot.solar), f(snapshot.ongrid),
                f(snapshot.meter), f(snapshot.number("Bat.GetStatus", "bat_temp")),
            ),
        )
        samples.add(sample)
        file.appendText(sample.line() + "\n")
    }

    fun since(time: Long): List<Sample> = samples.filter { it.time >= time }

    val size get() = samples.size

    fun clear() {
        samples.clear()
        file.delete()
    }

    fun csv(): String = "time_ms," + Sample.COLUMNS.joinToString(",") + "\n" +
        samples.joinToString("") { it.line().replace("NaN", "") + "\n" }

    private companion object {
        const val KEEP_MS = 7L * 24 * 60 * 60 * 1000
    }
}
