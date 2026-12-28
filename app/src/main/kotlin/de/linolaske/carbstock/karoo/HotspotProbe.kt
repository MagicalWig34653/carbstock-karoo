package de.linolaske.carbstock.karoo

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import kotlin.concurrent.thread

const val PROBE_PORT = 8737
private const val ANSWER = "CarbStock Karoo erreicht.\n"

/**
 * Can the iPhone reach the Karoo over its hotspot? For a few minutes after the page was opened, and never during a
 * ride, it answers every request with one fixed line; it reads nothing from the request and serves nothing else.
 */
class HotspotProbe(private val onHit: (from: String) -> Unit) {
    private var server: ServerSocket? = null

    val running get() = server != null

    fun start() {
        if (server != null) return
        val s = runCatching { ServerSocket(PROBE_PORT) }.getOrNull() ?: return
        server = s
        thread {
            while (!s.isClosed) runCatching {
                s.accept().use { c ->
                    c.soTimeout = 3000
                    c.getInputStream().read(ByteArray(1024))
                    c.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\n" +
                        "Content-Length: ${ANSWER.toByteArray().size}\r\nConnection: close\r\n\r\n$ANSWER").toByteArray())
                    onHit(c.inetAddress.hostAddress ?: "?")
                }
            }
        }
    }

    fun stop() {
        server?.close()
        server = null
    }

    /** The addresses of the Karoo in the local network. */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress!! }
    }.getOrDefault(emptyList())
}
