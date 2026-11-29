package com.mtabrzai.motion.tv

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : Activity(), MotionServer.Listener {

    private lateinit var gameView: GameView
    private lateinit var statusView: TextView
    private var server: MotionServer? = null
    private var broadcaster: DiscoveryBroadcaster? = null
    private var clientCount = 0

    private var originLat = 0.0
    private var originLon = 0.0
    private var hasOrigin = false
    private var headingRad = 0.0
    private var smoothForward = 0.0
    private var smoothRight = 0.0
    private var shownForward = 0.0
    private var shownRight = 0.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameView = GameView(this)
        statusView = TextView(this).apply {
            textSize = 20f
            setTextColor(Color.WHITE)
            setPadding(28, 28, 28, 28)
            setShadowLayer(6f, 2f, 2f, Color.BLACK)
        }
        val root = FrameLayout(this)
        root.addView(
            gameView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        root.addView(
            statusView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        )
        setContentView(root)
        server = MotionServer(PORT, this)
        server?.start()
        broadcaster = DiscoveryBroadcaster(
            udpPort = DISCOVERY_UDP_PORT,
            intervalMs = BEACON_INTERVAL_MS,
            wsAddressProvider = { "ws://${localIpAddress()}:$PORT" }
        )
        broadcaster?.start()
        updateStatus()
    }

    override fun onStarted() = updateStatus()

    override fun onClientConnected() {
        clientCount += 1
        updateStatus()
    }

    override fun onClientDisconnected() {
        clientCount = (clientCount - 1).coerceAtLeast(0)
        updateStatus()
    }

    override fun onError(message: String) {
        Log.w(TAG, "Server error: $message")
        updateStatus()
    }

    override fun onMessage(message: String) {
        try {
            val json = JSONObject(message)
            if (json.optString("type") != "location") return
            val acc = json.optDouble("acc", 0.0)
            if (acc > MAX_ACCURACY_M) return
            val lat = json.getDouble("lat")
            val lon = json.getDouble("lon")
            val headingDeg = json.optDouble("heading", Double.NaN)
            if (!headingDeg.isNaN()) headingRad = Math.toRadians(headingDeg)
            if (!hasOrigin) {
                originLat = lat
                originLon = lon
                hasOrigin = true
            }
            val metersPerDegreeLat = 111320.0
            val metersPerDegreeLon = 111320.0 * cos(Math.toRadians(originLat))
            val east = (lon - originLon) * metersPerDegreeLon
            val north = (lat - originLat) * metersPerDegreeLat
            val forward = east * sin(headingRad) + north * cos(headingRad)
            val right = east * cos(headingRad) - north * sin(headingRad)
            smoothForward += SMOOTHING_ALPHA * (forward - smoothForward)
            smoothRight += SMOOTHING_ALPHA * (right - smoothRight)
            if (abs(smoothForward - shownForward) < DEAD_ZONE_METERS &&
                abs(smoothRight - shownRight) < DEAD_ZONE_METERS
            ) return
            shownForward = smoothForward
            shownRight = smoothRight
            gameView.setPosition(shownRight, shownForward)
            updateStatus()
        } catch (e: Exception) {
            Log.w(TAG, "Ignoring malformed message", e)
        }
    }

    private fun updateStatus() {
        val ip = localIpAddress()
        val connection = if (clientCount > 0) "Phone connected" else "Waiting for phone..."
        val position = if (hasOrigin) {
            "F ${"%.2f".format(shownForward)} m, R ${"%.2f".format(shownRight)} m"
        } else {
            ""
        }
        statusView.text = buildString {
            append("ws://").append(ip).append(':').append(PORT).append('\n')
            append(connection)
            if (position.isNotEmpty()) {
                append('\n').append(position)
            }
        }
    }

    private fun localIpAddress(): String {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                for (address in networkInterface.inetAddresses) {
                    if (!address.isLoopbackAddress && address is Inet4Address) {
                        return address.hostAddress ?: "0.0.0.0"
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not read IP address", e)
        }
        return "0.0.0.0"
    }

    override fun onDestroy() {
        super.onDestroy()
        broadcaster?.stop()
        broadcaster = null
        try {
            server?.stop(1000)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to stop server", e)
        }
        server = null
    }

    companion object {
        private const val TAG = "MotionTv"
        const val PORT = 8080
        const val DISCOVERY_UDP_PORT = 8081
        private const val BEACON_INTERVAL_MS = 2000L
        private const val MAX_ACCURACY_M = 30.0
        private const val SMOOTHING_ALPHA = 0.4
        private const val DEAD_ZONE_METERS = 0.4
    }
}
