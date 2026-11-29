package com.mtabrzai.motion.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import org.java_websocket.client.WebSocketClient
import org.java_websocket.handshake.ServerHandshake
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.URI
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var ipInput: EditText
    private lateinit var connectButton: Button
    private lateinit var statusView: TextView
    private lateinit var locationView: TextView
    private lateinit var discoveredTvView: TextView

    private val handler = Handler(Looper.getMainLooper())
    private var fusedClient: FusedLocationProviderClient? = null
    private var wsClient: WebSocketClient? = null
    private var running = false
    private var userDisconnected = false
    private var tvIp = ""
    private var autoDiscoveredIp: String? = null
    private var pendingStartIp: String? = null
    private var discoverySocket: DatagramSocket? = null

    @Volatile
    private var discovering = false

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            locationView.text = getString(
                R.string.location_format,
                location.latitude,
                location.longitude,
                location.accuracy
            )
            sendLocation(location)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        ipInput = findViewById(R.id.ip_input)
        connectButton = findViewById(R.id.connect_button)
        statusView = findViewById(R.id.status_text)
        locationView = findViewById(R.id.location_text)
        discoveredTvView = findViewById(R.id.discovered_tv_text)
        ipInput.setText(getSharedPreferences(PREFS, MODE_PRIVATE).getString(KEY_TV_IP, ""))
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
        connectButton.setOnClickListener {
            if (running) {
                userDisconnected = true
                stopSession()
            } else {
                userDisconnected = false
                startSession()
            }
        }
        startDiscoveryListener()
    }

    private fun startDiscoveryListener() {
        discovering = true
        thread {
            try {
                val socket = DatagramSocket(DISCOVERY_UDP_PORT)
                discoverySocket = socket
                val buffer = ByteArray(2048)
                while (discovering) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.receive(packet)
                    } catch (e: Exception) {
                        if (discovering) Log.w(TAG, "Discovery receive failed", e)
                        break
                    }
                    try {
                        val json = JSONObject(String(packet.data, 0, packet.length, Charsets.UTF_8))
                        if (json.optString("type") != "motion-tv") continue
                        val ws = json.optString("ws")
                        val ip = ws.removePrefix("ws://").substringBefore(':')
                        if (ip.isNotEmpty()) handler.post { onTvDiscovered(ws, ip) }
                    } catch (e: Exception) {
                        Log.w(TAG, "Ignoring malformed beacon", e)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Discovery listener failed", e)
            }
        }
    }

    private fun onTvDiscovered(ws: String, ip: String) {
        autoDiscoveredIp = ip
        ipInput.setText(ip)
        discoveredTvView.text = getString(R.string.tv_discovered, ws)
        if (running || userDisconnected) return
        startSession(ip)
    }

    private fun startSession(forcedIp: String? = null) {
        val typed = ipInput.text.toString().trim().removePrefix("ws://").substringBefore(':')
        val ip = forcedIp ?: typed.ifEmpty { autoDiscoveredIp ?: "" }
        if (!hasLocationPermission()) {
            pendingStartIp = ip.ifEmpty { null }
            requestPermissions(
                arrayOf(
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ),
                REQUEST_LOCATION
            )
            return
        }
        if (ip.isEmpty()) {
            statusView.setText(R.string.enter_ip)
            return
        }
        tvIp = ip
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(KEY_TV_IP, ip).apply()
        running = true
        connectButton.setText(R.string.disconnect)
        connectWebSocket()
        startLocationUpdates()
    }

    private fun stopSession() {
        running = false
        handler.removeCallbacksAndMessages(null)
        try {
            fusedClient?.removeLocationUpdates(locationCallback)
        } catch (e: Exception) {
        }
        try {
            wsClient?.close()
        } catch (e: Exception) {
        }
        wsClient = null
        connectButton.setText(R.string.connect)
        statusView.setText(R.string.disconnected)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                val ip = pendingStartIp
                pendingStartIp = null
                startSession(ip)
            } else {
                statusView.setText(R.string.permission_required)
            }
        }
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun connectWebSocket() {
        statusView.setText(getString(R.string.connecting_to, tvIp, PORT))
        val client = object : WebSocketClient(URI("ws://$tvIp:$PORT")) {
            override fun onOpen(handshakedata: ServerHandshake) {
                statusView.setText(R.string.connected)
            }

            override fun onMessage(message: String) {
            }

            override fun onClose(code: Int, reason: String, remote: Boolean) {
                statusView.setText(R.string.tv_disconnected)
                scheduleReconnect()
            }

            override fun onError(ex: Exception) {
                statusView.setText(getString(R.string.connection_error, ex.message ?: ""))
                scheduleReconnect()
            }
        }
        wsClient = client
        client.connect()
    }

    private fun scheduleReconnect() {
        if (!running) return
        handler.postDelayed({
            if (running) connectWebSocket()
        }, RECONNECT_DELAY_MS)
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, UPDATE_INTERVAL_MS)
            .setMinUpdateIntervalMillis(MIN_UPDATE_INTERVAL_MS)
            .build()
        fusedClient?.requestLocationUpdates(request, locationCallback, Looper.getMainLooper())
    }

    private fun sendLocation(location: Location) {
        val client = wsClient
        if (client == null || !client.isOpen) return
        val json = JSONObject()
        json.put("type", "location")
        json.put("lat", location.latitude)
        json.put("lon", location.longitude)
        json.put("acc", location.accuracy.toDouble())
        client.send(json.toString())
    }

    override fun onDestroy() {
        super.onDestroy()
        discovering = false
        try {
            discoverySocket?.close()
        } catch (e: Exception) {
        }
        stopSession()
    }

    companion object {
        private const val TAG = "MotionMobile"
        private const val PREFS = "motion_prefs"
        private const val KEY_TV_IP = "tv_ip"
        private const val PORT = 8080
        private const val DISCOVERY_UDP_PORT = 8081
        private const val REQUEST_LOCATION = 1001
        private const val UPDATE_INTERVAL_MS = 500L
        private const val MIN_UPDATE_INTERVAL_MS = 250L
        private const val RECONNECT_DELAY_MS = 3000L
    }
}
