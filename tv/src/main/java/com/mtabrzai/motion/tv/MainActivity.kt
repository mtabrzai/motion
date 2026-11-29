package com.mtabrzai.motion.tv

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

class MainActivity : Activity(), MotionServer.Listener {

    private enum class Phase { WAITING_PHONE, SET_CENTER, CALIBRATE, READY, GAME_OVER }

    private lateinit var gameView: GameView
    private lateinit var instructionView: TextView
    private lateinit var scoreView: TextView
    private lateinit var statusView: TextView
    private var server: MotionServer? = null
    private var broadcaster: DiscoveryBroadcaster? = null
    private var clientCount = 0
    private var phase = Phase.WAITING_PHONE

    private var originLat = 0.0
    private var originLon = 0.0
    private var hasOrigin = false
    private var pendingCenterReset = false
    private var calibrated = false
    private var headingRad = 0.0
    private var smoothForward = 0.0
    private var smoothRight = 0.0
    private var shownForward = 0.0
    private var shownRight = 0.0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        gameView = GameView(this)
        gameView.listener = object : GameView.GameListener {
            override fun onScoreChanged(score: Int) {
                scoreView.text = getString(R.string.score_format, score)
            }

            override fun onGameOver(score: Int) {
                phase = Phase.GAME_OVER
                updateUi()
            }
        }
        instructionView = TextView(this).apply {
            textSize = 26f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(32, 48, 32, 32)
            setShadowLayer(8f, 2f, 2f, Color.BLACK)
        }
        scoreView = TextView(this).apply {
            textSize = 26f
            setTextColor(Color.rgb(255, 215, 0))
            setPadding(32, 48, 32, 32)
            setShadowLayer(8f, 2f, 2f, Color.BLACK)
            text = getString(R.string.score_format, 0)
        }
        statusView = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.LTGRAY)
            setPadding(24, 24, 24, 24)
            setShadowLayer(6f, 2f, 2f, Color.BLACK)
        }
        val root = FrameLayout(this)
        root.addView(
            gameView,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )
        root.addView(
            instructionView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            )
        )
        root.addView(
            scoreView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.END
            )
        )
        root.addView(
            statusView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.START
            )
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
        updateUi()
    }

    override fun onStarted() = updateUi()

    override fun onClientConnected() {
        clientCount += 1
        if (phase == Phase.WAITING_PHONE) phase = Phase.SET_CENTER
        updateUi()
    }

    override fun onClientDisconnected() {
        clientCount = (clientCount - 1).coerceAtLeast(0)
        updateUi()
    }

    override fun onError(message: String) {
        Log.w(TAG, "Server error: $message")
        updateUi()
    }

    override fun onMessage(message: String) {
        try {
            val json = JSONObject(message)
            when (json.optString("type")) {
                "center" -> {
                    pendingCenterReset = true
                    if (json.has("lat") && json.has("lon")) {
                        applyCenter(json.getDouble("lat"), json.getDouble("lon"))
                        pendingCenterReset = false
                    }
                    phase = Phase.CALIBRATE
                    updateUi()
                }
                "calibrate" -> {
                    val headingDeg = json.optDouble("heading", Double.NaN)
                    if (!headingDeg.isNaN()) headingRad = Math.toRadians(headingDeg)
                    calibrated = true
                    phase = Phase.READY
                    gameView.startGame()
                    updateUi()
                }
                "restart" -> {
                    phase = Phase.READY
                    gameView.startGame()
                    updateUi()
                }
                "location" -> handleLocation(json)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Ignoring malformed message", e)
        }
    }

    private fun handleLocation(json: JSONObject) {
        val headingDeg = json.optDouble("heading", Double.NaN)
        if (!calibrated && !headingDeg.isNaN()) headingRad = Math.toRadians(headingDeg)
        val lat = json.getDouble("lat")
        val lon = json.getDouble("lon")
        if (pendingCenterReset) {
            applyCenter(lat, lon)
            pendingCenterReset = false
            phase = Phase.CALIBRATE
            updateUi()
            return
        }
        if (!hasOrigin || phase != Phase.READY) return
        val acc = json.optDouble("acc", 0.0)
        if (acc > MAX_ACCURACY_M) return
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
        updateUi()
    }

    private fun applyCenter(lat: Double, lon: Double) {
        originLat = lat
        originLon = lon
        hasOrigin = true
        calibrated = false
        smoothForward = 0.0
        smoothRight = 0.0
        shownForward = 0.0
        shownRight = 0.0
        gameView.stopGame()
        gameView.setPosition(0.0, 0.0)
    }

    private fun updateUi() {
        instructionView.setText(
            when (phase) {
                Phase.WAITING_PHONE -> getString(R.string.instr_waiting)
                Phase.SET_CENTER -> getString(R.string.instr_set_center)
                Phase.CALIBRATE -> getString(R.string.instr_calibrate)
                Phase.READY -> getString(R.string.instr_ready)
                Phase.GAME_OVER -> getString(R.string.instr_gameover)
            }
        )
        val ip = localIpAddress()
        val connection = if (clientCount > 0) "Phone connected" else "Waiting for phone..."
        val position = if (hasOrigin && (phase == Phase.READY || phase == Phase.GAME_OVER)) {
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
