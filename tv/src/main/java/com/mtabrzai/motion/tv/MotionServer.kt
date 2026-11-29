package com.mtabrzai.motion.tv

import android.os.Handler
import android.os.Looper
import org.java_websocket.WebSocket
import org.java_websocket.handshake.ClientHandshake
import org.java_websocket.server.WebSocketServer
import java.net.InetSocketAddress

class MotionServer(
    port: Int,
    private val listener: Listener
) : WebSocketServer(InetSocketAddress("0.0.0.0", port)) {

    interface Listener {
        fun onStarted()
        fun onClientConnected()
        fun onClientDisconnected()
        fun onMessage(message: String)
        fun onError(message: String)
    }

    private val handler = Handler(Looper.getMainLooper())

    override fun onOpen(conn: WebSocket, handshake: ClientHandshake) {
        handler.post { listener.onClientConnected() }
    }

    override fun onClose(conn: WebSocket, code: Int, reason: String, remote: Boolean) {
        handler.post { listener.onClientDisconnected() }
    }

    override fun onMessage(conn: WebSocket, message: String) {
        handler.post { listener.onMessage(message) }
    }

    override fun onError(conn: WebSocket?, ex: Exception) {
        handler.post { listener.onError(ex.message ?: "unknown error") }
    }

    override fun onStart() {
        handler.post { listener.onStarted() }
    }

    fun broadcastMessage(message: String) {
        for (conn in connections) {
            try {
                conn.send(message)
            } catch (e: Exception) {
            }
        }
    }
}
