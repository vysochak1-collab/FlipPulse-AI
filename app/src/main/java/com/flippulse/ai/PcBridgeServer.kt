package com.flippulse.ai

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class PcBridgeServer(
    private val context: Context,
    private val port: Int = 8787,
    private val stateProvider: () -> String,
    private val onLog: (String) -> Unit
) {
    private val executor = Executors.newCachedThreadPool()
    private var serverSocket: ServerSocket? = null

    @Volatile
    var isRunning: Boolean = false

    fun getUrl(): String = "http://${getLocalIpAddress()}:$port"

    fun start() {
        if (isRunning) return
        isRunning = true
        executor.execute {
            try {
                val ss = ServerSocket(port)
                serverSocket = ss
                onLog("PC Bridge активний: ${getUrl()}")
                while (isRunning && !ss.isClosed) {
                    val client = try {
                        ss.accept()
                    } catch (_: Exception) {
                        break
                    }
                    executor.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                isRunning = false
                onLog("PC Bridge не вдалося запустити: ${e.message}")
            }
        }
    }

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (_: Exception) {
        }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 4000
            val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
            val requestLine = reader.readLine() ?: return
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
            }

            val path = requestLine.split(" ").getOrNull(1) ?: "/"
            val out = socket.getOutputStream()

            if (path.startsWith("/api/state")) {
                val jsonBytes = stateProvider().toByteArray(Charsets.UTF_8)
                writeHttp(out, "200 OK", "application/json; charset=utf-8", jsonBytes)
            } else if (path == "/api/ping") {
                val okBytes = """{"ok":true,"app":"FlipPulseAI","version":"${BuildConfig.VERSION_NAME}"}""".toByteArray(Charsets.UTF_8)
                writeHttp(out, "200 OK", "application/json; charset=utf-8", okBytes)
            } else {
                val htmlBytes = loadPcDeskAsset()
                writeHttp(out, "200 OK", "text/html; charset=utf-8", htmlBytes)
            }
        } catch (_: Exception) {
        } finally {
            try {
                socket.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun loadPcDeskAsset(): ByteArray {
        return try {
            context.assets.open("pc_desk.html").use { it.readBytes() }
        } catch (_: Exception) {
            "<html><body style='background:#090d16;color:#fff;font-family:sans-serif'><h2>FlipPulse PC Bridge</h2><p>API: /api/state</p></body></html>".toByteArray(Charsets.UTF_8)
        }
    }

    private fun writeHttp(out: OutputStream, status: String, contentType: String, body: ByteArray) {
        val header = buildString {
            append("HTTP/1.1 $status\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Access-Control-Allow-Origin: *\r\n")
            append("Cache-Control: no-store\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(header.toByteArray(Charsets.UTF_8))
        out.write(body)
        out.flush()
    }

    companion object {
        fun getLocalIpAddress(): String {
            return try {
                val ifaces = NetworkInterface.getNetworkInterfaces()
                while (ifaces.hasMoreElements()) {
                    val nif = ifaces.nextElement()
                    if (!nif.isUp || nif.isLoopback) continue
                    val addrs = nif.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress) {
                            val ip = addr.hostAddress ?: continue
                            if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                                return ip
                            }
                        }
                    }
                }
                "127.0.0.1"
            } catch (_: Exception) {
                "127.0.0.1"
            }
        }
    }
}
