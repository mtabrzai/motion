package com.mtabrzai.motion.tv

import android.util.Log
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.concurrent.thread

class DiscoveryBroadcaster(
    private val udpPort: Int,
    private val intervalMs: Long,
    private val wsAddressProvider: () -> String
) {

    private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    @Volatile
    private var running = false

    fun start() {
        if (running) return
        running = true
        thread = thread {
            try {
                val socket = DatagramSocket()
                socket.broadcast = true
                this.socket = socket
                while (running) {
                    val payload = JSONObject()
                        .put("type", "motion-tv")
                        .put("name", "Motion TV")
                        .put("ws", wsAddressProvider())
                        .toString()
                        .toByteArray(Charsets.UTF_8)
                    for (target in broadcastTargets()) {
                        try {
                            socket.send(DatagramPacket(payload, payload.size, target, udpPort))
                        } catch (e: Exception) {
                            Log.w(TAG, "Beacon to $target failed", e)
                        }
                    }
                    Thread.sleep(intervalMs)
                }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (e: Exception) {
                if (running) Log.w(TAG, "Discovery broadcaster failed", e)
            } finally {
                try {
                    this.socket?.close()
                } catch (e: Exception) {
                }
            }
        }
    }

    fun stop() {
        running = false
        try {
            socket?.close()
        } catch (e: Exception) {
        }
        thread?.interrupt()
        thread = null
        socket = null
    }

    private fun broadcastTargets(): List<InetAddress> {
        val targets = mutableListOf(InetAddress.getByName("255.255.255.255"))
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                for (address in networkInterface.interfaceAddresses) {
                    val ip = address.address
                    if (ip !is Inet4Address || ip.isLoopbackAddress) continue
                    val prefix = address.networkPrefixLength.toInt()
                    if (prefix < 1 || prefix > 31) continue
                    var ipInt = 0
                    for (b in ip.address) ipInt = (ipInt shl 8) or (b.toInt() and 0xFF)
                    val maskInt = -1 shl (32 - prefix)
                    val broadcastInt = (ipInt and maskInt) or maskInt.inv()
                    val broadcast = InetAddress.getByAddress(
                        byteArrayOf(
                            (broadcastInt shr 24).toByte(),
                            (broadcastInt shr 16).toByte(),
                            (broadcastInt shr 8).toByte(),
                            broadcastInt.toByte()
                        )
                    )
                    if (!targets.contains(broadcast)) targets.add(broadcast)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not compute subnet broadcast address", e)
        }
        return targets
    }

    companion object {
        private const val TAG = "DiscoveryBroadcaster"
    }
}
