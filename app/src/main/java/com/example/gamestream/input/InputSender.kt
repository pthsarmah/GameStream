package com.example.gamestream.input

import android.util.Log
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class InputSender {

    private var socket: DatagramSocket? = null
    private var targetAddress: InetAddress? = null
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()

    @Volatile
    var hostIp: String = "192.168.1.100"
        set(value) {
            field = value
            executor.execute {
                targetAddress = try { InetAddress.getByName(value) } catch (_: Exception) { null }
            }
        }

    fun start(ip: String) {
        hostIp = ip
        executor.execute {
            try {
                socket?.close()
                socket = DatagramSocket()
                targetAddress = InetAddress.getByName(ip)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start sender", e)
            }
        }
    }

    fun stop() {
        executor.execute {
            socket?.close()
            socket = null
            targetAddress = null
        }
    }

    fun shutdown() {
        try {
            socket?.close()
        } catch (_: Exception) {}
        executor.shutdownNow()
    }

    fun sendKeyDown(keycode: Int)   = sendEvent(TYPE_KEY_DOWN,   keycode)
    fun sendKeyUp(keycode: Int)     = sendEvent(TYPE_KEY_UP,     keycode)
    fun sendMouseDown(btnCode: Int) = sendEvent(TYPE_MOUSE_DOWN, btnCode)
    fun sendMouseUp(btnCode: Int)   = sendEvent(TYPE_MOUSE_UP,   btnCode)

    fun sendTap(normX: Float, normY: Float) {
        val nx = (normX * 65535).toInt().coerceIn(0, 65535)
        val ny = (normY * 65535).toInt().coerceIn(0, 65535)
        executor.execute {
            val sock = socket
            val addr = targetAddress
            if (sock == null || addr == null) return@execute
            val data = byteArrayOf(
                MAGIC,
                TYPE_TAP,
                (nx shr 8 and 0xFF).toByte(),
                (nx and 0xFF).toByte(),
                (ny shr 8 and 0xFF).toByte(),
                (ny and 0xFF).toByte()
            )
            try {
                val packet = DatagramPacket(data, data.size, addr, PORT)
                sock.send(packet)
            } catch (e: Exception) {
                Log.w(TAG, "Send tap failed: ${e.message}")
            }
        }
    }

    fun sendMouseMove(dx: Int, dy: Int) {
        executor.execute {
            val sock = socket
            val addr = targetAddress
            if (sock == null || addr == null) return@execute
            val data = byteArrayOf(
                MAGIC,
                TYPE_MOUSE_MOVE,
                (dx shr 8 and 0xFF).toByte(),
                (dx and 0xFF).toByte(),
                (dy shr 8 and 0xFF).toByte(),
                (dy and 0xFF).toByte()
            )
            try {
                val packet = DatagramPacket(data, data.size, addr, PORT)
                sock.send(packet)
            } catch (e: Exception) {
                Log.w(TAG, "Send mouse move failed: ${e.message}")
            }
        }
    }

    private fun sendEvent(type: Byte, keycode: Int) {
        executor.execute {
            val sock = socket
            val addr = targetAddress
            if (sock == null || addr == null) {
                Log.w(TAG, "sendEvent dropped: socket=${sock != null}, addr=$addr, hostIp=$hostIp")
                return@execute
            }
            val data = byteArrayOf(
                MAGIC,
                type,
                (keycode shr 8 and 0xFF).toByte(),
                (keycode and 0xFF).toByte()
            )
            try {
                val packet = DatagramPacket(data, data.size, addr, PORT)
                sock.send(packet)
            } catch (e: Exception) {
                Log.w(TAG, "Send failed: ${e.message}")
            }
        }
    }

    companion object {
        private const val TAG = "InputSender"
        private const val PORT = 5401
        private const val MAGIC: Byte = 0x49 // 'I'
        private const val TYPE_KEY_DOWN: Byte = 0x01
        private const val TYPE_KEY_UP: Byte = 0x02
        private const val TYPE_MOUSE_DOWN: Byte = 0x04
        private const val TYPE_MOUSE_UP:   Byte = 0x05
        private const val TYPE_MOUSE_MOVE: Byte = 0x03
        private const val TYPE_TAP:        Byte = 0x07

        const val BTN_LEFT   = 0x110
        const val BTN_RIGHT  = 0x111
        const val BTN_MIDDLE = 0x112
    }
}
