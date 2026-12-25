package ua.savchuk.marstek

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DataTest {
    @Test
    fun parsesScheduleFromStation() {
        val slots = Slot.parse("tim_0:8|0|18|30|127|-100|1 tim_1:0|0|0|0|0|0|0")
        assertEquals(Slot(0, "08:00", "18:30", 127, -100, true), slots[0])
        assertEquals("Щодня", slots[0].days())
        assertEquals(false, slots[1].enabled)
    }

    @Test
    fun splitsNightTariffAtMidnight() {
        val slots = Modes.nightTariff("23:00", "07:00", 800, 500)
        assertEquals(
            listOf("23:00-23:59 -800", "00:00-07:00 -800", "07:00-23:00 500"),
            slots.map { "${it.start}-${it.end} ${it.power}" },
        )
        assertEquals(listOf(0, 1, 2), slots.map { it.index })
    }

    @Test
    fun derivesBatteryFlowFromTheBalance() {
        val snapshot = Snapshot()
        snapshot.put("ES.GetStatus", JSONObject("""{"pv_power":900,"ongrid_power":300,"offgrid_power":50}"""))
        assertEquals(550.0, snapshot.batteryFlow!!, 0.0)
        snapshot.invertOngrid = true
        assertEquals(1150.0, snapshot.batteryFlow!!, 0.0)
    }

    @Test
    fun keepsHistoryAcrossRestarts() {
        val file = File.createTempFile("history", ".csv").apply { deleteOnExit() }
        val demo = DemoStation()
        val snapshot = Snapshot()
        snapshot.put("ES.GetStatus", demo.call("ES.GetStatus"))
        History(file).add(snapshot)
        val restored = History(file)
        assertEquals(1, restored.size)
        assertTrue(restored.since(0)[0].values[Sample.TEMP].isNaN())
        assertEquals(snapshot.soc!!.toFloat(), restored.since(0)[0].values[Sample.SOC])
    }

    @Test
    fun demoStationRemembersWrites() {
        val demo = DemoStation()
        demo.call("ES.SetMode", Modes.manual(Slot(2, "01:00", "02:00", 31, 200, true)))
        val mode = demo.call("ES.GetMode")
        assertEquals("Manual", mode.getString("mode"))
        assertEquals("Будні", Slot.parse(mode.getString("manual_cfg")).single().days())
    }
}
