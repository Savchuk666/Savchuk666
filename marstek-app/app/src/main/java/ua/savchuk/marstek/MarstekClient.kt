package ua.savchuk.marstek

import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicInteger

/** Error returned by the station itself. */
class MarstekException(val code: Int, message: String, val detail: Int = 0) : IOException(message) {
    /** The model or firmware has no such method. */
    val unsupported get() = code == -32601 || detail == 424 || detail == 425
}

/** Anything that can answer Open API requests: a real station or the demo one. */
interface Station {
    fun call(method: String, params: JSONObject = JSONObject().put("id", 0)): JSONObject
}

data class Device(val model: String, val firmware: String, val ip: String, val bleMac: String)

/**
 * Client for the Marstek local Open API (JSON over UDP).
 * All calls block, so run them off the main thread.
 */
class MarstekClient(
    private val host: String = "",
    private val port: Int = DEFAULT_PORT,
    private val timeoutMs: Int = 2500,
    private val attempts: Int = 3,
) : Station {
    private val nextId = AtomicInteger(1)

    /** Some firmware answers only to the API port, so bind to it when it is free. */
    private fun openSocket(): DatagramSocket = try {
        DatagramSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(this@MarstekClient.port))
        }
    } catch (e: SocketException) {
        DatagramSocket()
    }

    override fun call(method: String, params: JSONObject): JSONObject {
        val address = InetAddress.getByName(host)
        val id = nextId.getAndIncrement()
        val payload = JSONObject().put("id", id).put("method", method).put("params", params)
            .toString().toByteArray()
        // The screen and the service share the port, so only one may wait for answers.
        synchronized(LOCK) { openSocket().use { socket ->
            repeat(attempts) {
                socket.send(DatagramPacket(payload, payload.size, address, port))
                val deadline = System.currentTimeMillis() + timeoutMs
                while (true) {
                    val (json, from) = receive(socket, deadline) ?: break
                    // Skip other senders, late answers and our own echoed request.
                    if (from != address || json.optInt("id", -1) != id) continue
                    json.optJSONObject("error")?.let {
                        throw MarstekException(it.optInt("code"), it.optString("message", "error"), it.optInt("data"))
                    }
                    return json.optJSONObject("result") ?: continue
                }
            }
        } }
        throw SocketTimeoutException("Станція $host не відповідає")
    }

    fun discover(targets: List<InetAddress>, listenMs: Int = 3000): List<Device> {
        val payload = JSONObject().put("id", 0).put("method", "Marstek.GetDevice")
            .put("params", JSONObject().put("ble_mac", "0")).toString().toByteArray()
        val found = LinkedHashMap<String, Device>()
        synchronized(LOCK) { openSocket().use { socket ->
            socket.broadcast = true
            repeat(2) {
                for (target in targets) {
                    try {
                        socket.send(DatagramPacket(payload, payload.size, target, port))
                    } catch (e: IOException) {
                        // This interface cannot broadcast; try the others.
                    }
                }
                val deadline = System.currentTimeMillis() + listenMs / 2
                while (true) {
                    val (json, from) = receive(socket, deadline) ?: break
                    val result = json.optJSONObject("result") ?: continue
                    val model = result.optString("device")
                    if (model.isEmpty()) continue
                    val ip = from.hostAddress ?: continue
                    found[ip] = Device(model, result.optString("ver"), ip, result.optString("ble_mac"))
                }
            }
        } }
        return found.values.toList()
    }

    /** Next JSON datagram, or null once the deadline passes. */
    private fun receive(socket: DatagramSocket, deadline: Long): Pair<JSONObject, InetAddress>? {
        val buffer = ByteArray(8192)
        while (true) {
            val left = deadline - System.currentTimeMillis()
            if (left <= 0) return null
            socket.soTimeout = left.toInt()
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (e: SocketTimeoutException) {
                return null
            }
            try {
                return JSONObject(String(packet.data, 0, packet.length)) to packet.address
            } catch (e: JSONException) {
                // Not for us.
            }
        }
    }

    companion object {
        private val LOCK = Any()
        const val DEFAULT_PORT = 30000
    }
}
