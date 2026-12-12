package rocks.aston.hongguotv.core.data.input

import java.io.ByteArrayOutputStream
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal data class LanRequest(val method: String, val path: String, val headers: Map<String, String>, val body: String)
internal data class LanResponse(val status: Int, val contentType: String = "application/json; charset=utf-8", val body: String = "", val headers: Map<String, String> = emptyMap())

/** A bounded companion endpoint. It cannot dispatch to app, account or media APIs. */
internal class LanInputServer(
    val address: Inet4Address,
    requestedPort: Int,
    scope: CoroutineScope,
    private val handler: suspend (LanRequest) -> LanResponse,
) : AutoCloseable {
    private val listener = ServerSocket().apply { reuseAddress = false; bind(InetSocketAddress(address, requestedPort), 8) }
    val port: Int get() = listener.localPort
    val host: String = "${address.hostAddress}:$port"
    private val clients = java.util.concurrent.ConcurrentHashMap.newKeySet<Socket>()
    private val permits = Semaphore(8)
    private val acceptJob: Job = scope.launch(Dispatchers.IO) {
        while (!listener.isClosed) {
            val client = try { listener.accept() } catch (_: java.io.IOException) { break }
            if (clients.size >= 8) { client.close(); continue }
            clients.add(client)
            launch {
                permits.withPermit {
                    try { serve(client) } finally { clients.remove(client); runCatching { client.close() } }
                }
            }
        }
    }

    private suspend fun serve(socket: Socket) {
        socket.soTimeout = 5_000
        if (!privateIpv4(socket.inetAddress) && !socket.inetAddress.isLoopbackAddress) return
        val response = try {
            val request = readRequest(socket)
            when {
                request.headers["host"] != host -> LanResponse(404)
                request.headers["sec-fetch-site"] == "cross-site" -> LanResponse(403)
                request.headers["origin"].let { it != null && it != "http://$host" && !(request.path.startsWith("/input/") && it == "null") } -> LanResponse(403)
                else -> handler(request)
            }
        } catch (error: CancellationException) { throw error
        } catch (_: InvalidHttp) { LanResponse(400)
        } catch (_: java.io.IOException) { return
        } catch (_: Exception) { LanResponse(500) }
        val bytes = response.body.toByteArray(Charsets.UTF_8)
        val phrase = when (response.status) { 200 -> "OK"; 307 -> "Temporary Redirect"; 400 -> "Bad Request"; 403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"; 409 -> "Conflict"; 410 -> "Gone"; else -> "Error" }
        val headers = buildString {
            append("HTTP/1.1 ${response.status} $phrase\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n")
            append("Content-Type: ${response.contentType}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n")
            append("Content-Security-Policy: default-src 'none'; script-src 'self'; style-src 'unsafe-inline'; connect-src 'self'; form-action 'self'; frame-ancestors 'none'; base-uri 'none'\r\n")
            response.headers.forEach { (name, value) -> require(!name.contains('\r') && !value.contains('\r') && !value.contains('\n')); append("$name: $value\r\n") }
            append("\r\n")
        }
        runCatching { socket.getOutputStream().apply { write(headers.toByteArray(Charsets.US_ASCII)); write(bytes); flush() } }
    }

    private fun readRequest(socket: Socket): LanRequest {
        val input = socket.getInputStream()
        val head = ByteArrayOutputStream()
        var last = 0
        while (true) {
            val next = input.read()
            if (next < 0 || head.size() >= 8192) throw InvalidHttp()
            head.write(next)
            last = (last shl 8) or next
            if (last == 0x0d0a0d0a) break
        }
        val lines = head.toString("US-ASCII").removeSuffix("\r\n\r\n").split("\r\n")
        val parts = lines.first().split(' ')
        if (parts.size != 3 || parts[2] !in listOf("HTTP/1.0", "HTTP/1.1") || parts[1].length > 256 || !parts[1].startsWith('/') || parts[1].contains('#')) throw InvalidHttp()
        val headers = LinkedHashMap<String, String>()
        for (line in lines.drop(1)) {
            val colon = line.indexOf(':')
            if (colon <= 0) throw InvalidHttp()
            val key = line.substring(0, colon).lowercase(Locale.ROOT)
            if (!key.matches(Regex("[a-z0-9-]+")) || headers.put(key, line.substring(colon + 1).trim()) != null) throw InvalidHttp()
        }
        if (headers.containsKey("transfer-encoding")) throw InvalidHttp()
        val length = headers["content-length"]?.toIntOrNull() ?: if (parts[0] == "POST") throw InvalidHttp() else 0
        if (length !in 0..4096) throw InvalidHttp()
        val body = ByteArray(length)
        var offset = 0
        while (offset < length) { val count = input.read(body, offset, length - offset); if (count <= 0) throw InvalidHttp(); offset += count }
        val decoded = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(body)).toString()
        return LanRequest(parts[0], parts[1], headers, decoded)
    }

    override fun close() {
        runCatching { listener.close() }; clients.forEach { runCatching { it.close() } }; acceptJob.cancel()
    }

    private class InvalidHttp : Exception()
    companion object {
        fun privateIpv4(address: InetAddress): Boolean {
            if (address !is Inet4Address) return false
            val a = address.address.map { it.toInt() and 255 }
            return a[0] == 10 || a[0] == 172 && a[1] in 16..31 || a[0] == 192 && a[1] == 168
        }

        fun selectAddress(): Inet4Address {
            runCatching {
                DatagramSocket().use { socket ->
                    socket.connect(InetAddress.getByName("1.1.1.1"), 53)
                    socket.localAddress.takeIf(::privateIpv4) as? Inet4Address
                }
            }.getOrNull()?.let { return it }
            NetworkInterface.getNetworkInterfaces()?.toList()?.filter { it.isUp && !it.isLoopback }?.forEach { network ->
                network.inetAddresses.toList().firstOrNull(::privateIpv4)?.let { return it as Inet4Address }
            }
            throw java.io.IOException("未找到局域网连接，可继续使用遥控器输入")
        }
    }
}
