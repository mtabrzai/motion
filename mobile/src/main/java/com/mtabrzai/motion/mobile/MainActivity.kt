package com.mtabrzai.motion.mobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.AdapterView
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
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
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

class MainActivity : Activity() {

    private lateinit var ipInput: EditText
    private lateinit var gpsSwitch: Switch
    private lateinit var roomSizeSpinner: Spinner
    private lateinit var difficultySpinner: Spinner
    private lateinit var connectButton: Button
    private lateinit var setCenterButton: Button
    private lateinit var calibrateButton: Button
    private lateinit var restartButton: Button
    private lateinit var statusView: TextView
    private lateinit var locationView: TextView
    private lateinit var discoveredTvView: TextView
    private lateinit var phoneInstructionView: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val sensorManager by lazy { getSystemService(Context.SENSOR_SERVICE) as SensorManager }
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

    private var azimuthDeg = 0f
    private var calibratedHeadingDeg: Float? = null
    private val accelerometerReading = FloatArray(3)
    private val magnetometerReading = FloatArray(3)
    private var gravityX = 0f
    private var gravityY = 0f
    private var gravityZ = 0f
    private var linearX = 0f
    private var linearY = 0f
    private var linearZ = 0f
    private val rotationMatrix = FloatArray(9)
    private var hasRotationMatrix = false
    private var lastSensorNs = 0L
    private var velX = 0.0
    private var velY = 0.0
    private var posRight = 0.0
    private var posForward = 0.0
    private var motionSensorRegistered = false
    private var lastKnownLocation: Location? = null
    private var lastSentLocation: Location? = null
    private var lastSentTimeMs = 0L

    private val hasLinearSensor: Boolean
        get() = sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION) != null

    private val sensorListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            when (event.sensor.type) {
                Sensor.TYPE_ACCELEROMETER -> {
                    System.arraycopy(event.values, 0, accelerometerReading, 0, accelerometerReading.size)
                    if (!hasLinearSensor) {
                        gravityX = 0.9f * gravityX + 0.1f * accelerometerReading[0]
                        gravityY = 0.9f * gravityY + 0.1f * accelerometerReading[1]
                        gravityZ = 0.9f * gravityZ + 0.1f * accelerometerReading[2]
                        linearX = accelerometerReading[0] - gravityX
                        linearY = accelerometerReading[1] - gravityY
                        linearZ = accelerometerReading[2] - gravityZ
                        integrate(event.timestamp)
                    }
                }
                Sensor.TYPE_MAGNETIC_FIELD ->
                    System.arraycopy(event.values, 0, magnetometerReading, 0, magnetometerReading.size)
                Sensor.TYPE_LINEAR_ACCELERATION -> {
                    linearX = event.values[0]
                    linearY = event.values[1]
                    linearZ = event.values[2]
                    integrate(event.timestamp)
                }
                Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GAME_ROTATION_VECTOR -> {
                    SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                    hasRotationMatrix = true
                }
            }
            updateAzimuth()
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        }
    }

    private fun integrate(tsNs: Long) {
        if (!running || gpsSwitch.isChecked) return
        if (lastSensorNs == 0L) {
            lastSensorNs = tsNs
            return
        }
        val dt = (tsNs - lastSensorNs) / 1e9
        lastSensorNs = tsNs
        if (dt <= 0.0 || dt > 0.1) return
        var ax: Double
        var ay: Double
        if (hasRotationMatrix) {
            val east = rotationMatrix[0] * linearX + rotationMatrix[1] * linearY + rotationMatrix[2] * linearZ
            val north = rotationMatrix[3] * linearX + rotationMatrix[4] * linearY + rotationMatrix[5] * linearZ
            val heading = Math.toRadians((calibratedHeadingDeg ?: azimuthDeg).toDouble())
            ax = east * cos(heading) - north * sin(heading)
            ay = east * sin(heading) + north * cos(heading)
        } else {
            ax = linearX.toDouble()
            ay = linearY.toDouble()
        }
        if (abs(ax) < ACCEL_DEADBAND_MS2) ax = 0.0
        if (abs(ay) < ACCEL_DEADBAND_MS2) ay = 0.0
        velX += ax * dt
        velY += ay * dt
        val damping = exp(-dt * VELOCITY_DAMPING_PER_SECOND)
        velX *= damping
        velY *= damping
        velX = velX.coerceIn(-MAX_VELOCITY_MS, MAX_VELOCITY_MS)
        velY = velY.coerceIn(-MAX_VELOCITY_MS, MAX_VELOCITY_MS)
        posRight = (posRight + velX * dt).coerceIn(-MAX_POSITION_M, MAX_POSITION_M)
        posForward = (posForward + velY * dt).coerceIn(-MAX_POSITION_M, MAX_POSITION_M)
    }

    private fun updateAzimuth() {
        val rotation = FloatArray(9)
        val inclination = FloatArray(15)
        if (SensorManager.getRotationMatrix(rotation, inclination, accelerometerReading, magnetometerReading)) {
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotation, orientation)
            val deg = Math.toDegrees(orientation[0].toDouble()).toFloat()
            azimuthDeg = if (deg < 0f) deg + 360f else deg
        }
    }

    private val locationCallback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            val location = result.lastLocation ?: return
            lastKnownLocation = location
            locationView.text = getString(
                R.string.location_format,
                location.latitude,
                location.longitude,
                location.accuracy
            )
            val last = lastSentLocation
            val now = System.currentTimeMillis()
            val movedEnough = last == null || last.distanceTo(location) > MIN_SEND_DISTANCE_M
            val heartbeatDue = now - lastSentTimeMs > HEARTBEAT_MS
            if (movedEnough || heartbeatDue) {
                lastSentLocation = location
                lastSentTimeMs = now
                sendLocation(location)
            }
        }
    }

    private val motionSender = object : Runnable {
        override fun run() {
            if (running && !gpsSwitch.isChecked) {
                val client = wsClient
                if (client != null && client.isOpen) {
                    val json = JSONObject()
                    json.put("type", "motion")
                    json.put("forward", posForward)
                    json.put("right", posRight)
                    client.send(json.toString())
                }
                locationView.text = "Motion forward ${"%.2f".format(posForward)} m · right ${"%.2f".format(posRight)} m"
            }
            handler.postDelayed(this, MOTION_SEND_MS)
        }
    }

    private val configChangeListener = object : AdapterView.OnItemSelectedListener {
        override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
            sendConfig()
        }

        override fun onNothingSelected(parent: AdapterView<*>?) {
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        ipInput = findViewById(R.id.ip_input)
        gpsSwitch = findViewById(R.id.gps_switch)
        roomSizeSpinner = findViewById(R.id.room_size_spinner)
        difficultySpinner = findViewById(R.id.difficulty_spinner)
        connectButton = findViewById(R.id.connect_button)
        setCenterButton = findViewById(R.id.set_center_button)
        calibrateButton = findViewById(R.id.calibrate_button)
        restartButton = findViewById(R.id.restart_button)
        statusView = findViewById(R.id.status_text)
        locationView = findViewById(R.id.location_text)
        discoveredTvView = findViewById(R.id.discovered_tv_text)
        phoneInstructionView = findViewById(R.id.phone_instruction)
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val savedTvIp = prefs.getString(KEY_TV_IP, "") ?: ""
        ipInput.setText(savedTvIp)
        roomSizeSpinner.setSelection(2)
        difficultySpinner.setSelection(0)
        roomSizeSpinner.onItemSelectedListener = configChangeListener
        difficultySpinner.onItemSelectedListener = configChangeListener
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
        gpsSwitch.setOnCheckedChangeListener { _, _ ->
            if (running) {
                userDisconnected = false
                stopSession()
                startSession()
            }
        }
        setCenterButton.setOnClickListener {
            if (gpsSwitch.isChecked) {
                val json = JSONObject().put("type", "center")
                lastKnownLocation?.let {
                    json.put("lat", it.latitude)
                    json.put("lon", it.longitude)
                }
                sendControl(json)
            } else {
                posRight = 0.0
                posForward = 0.0
                velX = 0.0
                velY = 0.0
                sendControl(JSONObject().put("type", "center"))
            }
            statusView.text = getString(R.string.center_sent)
        }
        calibrateButton.setOnClickListener {
            calibratedHeadingDeg = azimuthDeg
            val json = JSONObject()
                .put("type", "calibrate")
                .put("heading", (calibratedHeadingDeg ?: 0f).toDouble())
            sendControl(json)
            statusView.text = getString(R.string.calibrated, calibratedHeadingDeg ?: 0f)
        }
        restartButton.setOnClickListener {
            sendControl(JSONObject().put("type", "restart"))
            statusView.text = getString(R.string.restart_sent)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
        startDiscoveryListener()
        if (savedTvIp.isNotBlank()) {
            handler.postDelayed({
                if (!running && !userDisconnected) startSession(savedTvIp)
            }, AUTO_RECONNECT_DELAY_MS)
        }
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
        val useGps = gpsSwitch.isChecked
        if (useGps && !hasLocationPermission()) {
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
        lastSentLocation = null
        lastSensorNs = 0L
        connectButton.setText(R.string.disconnect)
        if (useGps) {
            unregisterMotionSensors()
            startLocationUpdates()
        } else {
            registerMotionSensors()
        }
        connectWebSocket()
        handler.post(motionSender)
    }

    private fun registerMotionSensors() {
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_GAME)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_GAME)
        }
        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        rotationSensor?.let {
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_GAME)
        }
        motionSensorRegistered = true
    }

    private fun unregisterMotionSensors() {
        if (!motionSensorRegistered) return
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensorManager.unregisterListener(sensorListener, it)
            sensorManager.registerListener(sensorListener, it, SensorManager.SENSOR_DELAY_UI)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_LINEAR_ACCELERATION)?.let {
            sensorManager.unregisterListener(sensorListener, it)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)?.let {
            sensorManager.unregisterListener(sensorListener, it)
        }
        sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)?.let {
            sensorManager.unregisterListener(sensorListener, it)
        }
        motionSensorRegistered = false
    }

    private fun stopSession() {
        running = false
        handler.removeCallbacksAndMessages(null)
        unregisterMotionSensors()
        try {
            fusedClient?.removeLocationUpdates(locationCallback)
        } catch (e: Exception) {
        }
        try {
            wsClient?.close()
        } catch (e: Exception) {
        }
        wsClient = null
        lastSentLocation = null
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
                handler.post {
                    statusView.setText(R.string.connected)
                    sendConfig()
                }
            }

            override fun onMessage(message: String) {
                try {
                    val json = JSONObject(message)
                    if (json.optString("type") == "phase") {
                        val p = json.optString("phase")
                        handler.post { phoneInstructionView.text = getString(phoneInstructionFor(p)) }
                    }
                } catch (e: Exception) {
                }
            }

            override fun onClose(code: Int, reason: String, remote: Boolean) {
                handler.post {
                    statusView.setText(R.string.tv_disconnected)
                    scheduleReconnect()
                }
            }

            override fun onError(ex: Exception) {
                handler.post {
                    statusView.setText(getString(R.string.connection_error, ex.message ?: ""))
                    scheduleReconnect()
                }
            }
        }
        wsClient = client
        client.connect()
    }

    private fun phoneInstructionFor(phase: String): Int = when (phase) {
        "SET_CENTER" -> R.string.instr_set_center
        "CALIBRATE" -> R.string.instr_calibrate
        "VERIFY_FORWARD" -> R.string.instr_verify_forward
        "VERIFY_LEFT" -> R.string.instr_verify_left
        "VERIFY_RIGHT" -> R.string.instr_verify_right
        "VERIFY_BACK" -> R.string.instr_verify_back
        "READY" -> R.string.instr_ready
        "GAME_OVER" -> R.string.instr_gameover
        else -> R.string.instr_waiting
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

    private fun sendConfig() {
        if (!::roomSizeSpinner.isInitialized || !::difficultySpinner.isInitialized) return
        val roomIndex = roomSizeSpinner.selectedItemPosition.coerceIn(0, ROOM_WIDTHS_FT.lastIndex)
        val json = JSONObject()
            .put("type", "config")
            .put("widthFt", ROOM_WIDTHS_FT[roomIndex])
            .put("depthFt", ROOM_DEPTHS_FT[roomIndex])
            .put("level", difficultySpinner.selectedItemPosition + 1)
        sendControl(json)
    }

    private fun sendControl(json: JSONObject) {
        val client = wsClient
        if (client != null && client.isOpen) client.send(json.toString())
    }

    private fun sendLocation(location: Location) {
        val client = wsClient
        if (client == null || !client.isOpen) return
        val json = JSONObject()
        json.put("type", "location")
        json.put("lat", location.latitude)
        json.put("lon", location.longitude)
        json.put("acc", location.accuracy.toDouble())
        json.put("heading", (calibratedHeadingDeg ?: azimuthDeg).toDouble())
        client.send(json.toString())
    }

    override fun onDestroy() {
        super.onDestroy()
        sensorManager.unregisterListener(sensorListener)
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
        private const val UPDATE_INTERVAL_MS = 250L
        private const val MIN_UPDATE_INTERVAL_MS = 100L
        private const val MIN_SEND_DISTANCE_M = 0.7f
        private const val HEARTBEAT_MS = 2000L
        private const val MOTION_SEND_MS = 100L
        private const val RECONNECT_DELAY_MS = 3000L
        private const val AUTO_RECONNECT_DELAY_MS = 800L
        private const val ACCEL_DEADBAND_MS2 = 0.22
        private const val VELOCITY_DAMPING_PER_SECOND = 3.0
        private const val MAX_VELOCITY_MS = 1.8
        private const val MAX_POSITION_M = 4.0
        private val ROOM_WIDTHS_FT = doubleArrayOf(3.0, 3.0, 4.0, 6.0)
        private val ROOM_DEPTHS_FT = doubleArrayOf(4.0, 5.0, 6.0, 8.0)
    }
}
