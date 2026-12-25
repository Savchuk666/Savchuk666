package ua.savchuk.marstek

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import kotlin.concurrent.thread

class MarstekClientTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    /** Fake station answering one request with the given datagrams. */
    private fun station(answers: (JSONObject) -> List<String>): DatagramSocket {
        val socket = DatagramSocket(0, loopback)
        thread(isDaemon = true) {
            val packet = DatagramPacket(ByteArray(4096), 4096)
            socket.receive(packet)
            val request = JSONObject(String(packet.data, 0, packet.length))
            for (answer in answers(request)) {
                val bytes = answer.toByteArray()
                socket.send(DatagramPacket(bytes, bytes.size, packet.socketAddress))
            }
        }
        return socket
    }

    // The fake holds its port, so the client falls back to an ephemeral one.
    private fun <T> withStation(answers: (JSONObject) -> List<String>, test: (MarstekClient) -> T): T =
        station(answers).use { test(MarstekClient("127.0.0.1", it.localPort, timeoutMs = 500, attempts = 1)) }

    @Test
    fun returnsResultAndSkipsStrayDatagrams() {
        val result = withStation({ request ->
            val id = request.getInt("id")
            listOf("garbage", """{"id":999,"result":{"bat_soc":1}}""", """{"id":$id,"result":{"bat_soc":57}}""")
        }) { it.call("ES.GetStatus") }
        assertEquals(57, result.getInt("bat_soc"))
    }

    @Test
    fun reportsStationError() {
        val error = assertThrows(MarstekException::class.java) {
            withStation({ request ->
                listOf("""{"id":${request.getInt("id")},"error":{"code":-32601,"message":"Method not found"}}""")
            }) { it.call("PV.GetStatus") }
        }
        assertEquals(true, error.unsupported)
    }

    @Test
    fun timesOutWhenSilent() {
        assertThrows(SocketTimeoutException::class.java) {
            withStation({ emptyList() }) { it.call("ES.GetStatus") }
        }
    }

    @Test
    fun discoversDevice() {
        val devices = withStation({
            listOf("""{"id":0,"result":{"device":"VenusC","ver":147,"ble_mac":"aa"}}""")
        }) { it.discover(listOf(loopback), listenMs = 600) }
        assertEquals("VenusC", devices.single().model)
        assertEquals("127.0.0.1", devices.single().ip)
    }

    @Test
    fun buildsModeParams() {
        assertEquals(127, Modes.weekSet(List(7) { true }))
        assertEquals(3, Modes.weekSet(listOf(true, true, false, false, false, false, false)))
        val config = Modes.passive(-200, 3600).getJSONObject("config")
        assertEquals("Passive", config.getString("mode"))
        assertEquals(-200, config.getJSONObject("passive_cfg").getInt("power"))
        assertEquals(true, Modes.isTime("23:59"))
        assertEquals(false, Modes.isTime("24:00"))
    }
}
