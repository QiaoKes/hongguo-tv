package rocks.aston.hongguotv.core.media

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore

/** A deliberately small media-only HTTP surface. It never accepts a URL or a filesystem path. */
internal class LoopbackMediaServer(
    private val scope: CoroutineScope,
    private val acquire: suspend (String) -> MediaReadLease?,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : AutoCloseable {
    private val listener = ServerSocket().apply {
        reuseAddress = false
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16)
        soTimeout = 1_000
    }
    private val closed = AtomicBoolean(false)
    private val connections = Collections.synchronizedSet(mutableSetOf<Socket>())
    private val permits = Semaphore(16)
    private var acceptJob: Job? = null
    private val statuses = linkedMapOf<String, LocalMediaHttpStatus>()
    init { acceptJob = scope.launch(Dispatchers.IO) {
        try {
            while (!closed.get()) {
                currentCoroutineContext().ensureActive()
                val socket = try { listener.accept() } catch (_: SocketTimeoutException) { continue }
                if (!permits.tryAcquire()) { socket.close(); continue }
                connections.add(socket)
                launch {
                    try { socket.use { serve(it) } }
                    catch (error: CancellationException) { throw error }
                    catch (_: IOException) { /* disconnected peer; no upstream URL is logged */ }
                    finally { connections.remove(socket); permits.release() }
                }
            }
        } catch (_: IOException) {
            if (!closed.get()) close()
        } finally { close() }
    } }

    val port: Int get() = listener.localPort
    fun uri(token: String): String = "http://127.0.0.1:$port/minireel-proxy/media/$token.mp4"

    fun status(mediaId: String): LocalMediaHttpStatus? = synchronized(statuses) {
        pruneStatuses(nowMs())
        statuses[mediaId]
    }

    private fun recordStatus(mediaId: String, status: Int) = synchronized(statuses) {
        val now = nowMs()
        pruneStatuses(now)
        statuses.remove(mediaId)
        statuses[mediaId] = LocalMediaHttpStatus(status, now)
        while (statuses.size > 24) statuses.remove(statuses.keys.first())
    }

    private fun pruneStatuses(now: Long) {
        statuses.entries.removeAll { now - it.value.atMs !in 0 until 30 * 60 * 1000L }
    }

    private suspend fun serve(socket: Socket) {
        socket.soTimeout = 5_000
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        val output = BufferedOutputStream(socket.getOutputStream(), 64 * 1024)
        val line = readLine(input, 4096) ?: return
        val parts = line.split(' ')
        if (parts.size != 3 || parts[2] !in setOf("HTTP/1.0", "HTTP/1.1")) { send(output, 400); return }
        val headers = mutableMapOf<String, String>()
        var headerBytes = line.length
        while (true) {
            val header = readLine(input, 8192) ?: return
            headerBytes += header.length + 2
            if (headerBytes > 32 * 1024) { send(output, 431); return }
            if (header.isEmpty()) break
            val colon = header.indexOf(':')
            if (colon <= 0) { send(output, 400); return }
            val name = header.take(colon).lowercase()
            val value = header.substring(colon + 1).trim()
            headers[name] = headers[name]?.let { "$it,$value" } ?: value
        }
        val host = headers["host"]
        if (host != "127.0.0.1:$port" && host != "localhost:$port") { send(output, 403); return }
        val token = PATH.matchEntire(parts[1])?.groupValues?.get(1)
        if (token == null) { send(output, 404); return }
        val method = parts[0]
        if (method == "OPTIONS") {
            send(output, 204, mapOf("Access-Control-Allow-Methods" to "GET, HEAD, OPTIONS",
                "Access-Control-Allow-Headers" to "Range, If-Range"))
            return
        }
        if (method != "GET" && method != "HEAD") { send(output, 405, mapOf("Allow" to "GET, HEAD, OPTIONS")); return }
        val lease = acquire(token)
        if (lease == null) { send(output, 404, mediaId = token); return }
        lease.use {
            val source = it.bytes
            var range = try { ByteRange.parse(headers["range"], source.byteLength) }
            catch (_: UnsatisfiableRange) {
                send(output, 416, mapOf("Content-Range" to "bytes */${source.byteLength}"), mediaId = token)
                return
            }
            if (range.partial && !headers["if-range"].isNullOrEmpty() && headers["if-range"] != source.validator)
                range = ByteRange(0, source.byteLength - 1, false)
            val responseHeaders = linkedMapOf(
                "Content-Type" to "video/mp4",
                "Accept-Ranges" to "bytes",
                "Cache-Control" to "private, max-age=3600",
                "ETag" to source.validator,
                "Content-Length" to range.size.toString(),
            )
            if (range.partial) responseHeaders["Content-Range"] = "bytes ${range.start}-${range.end}/${source.byteLength}"
            val status = if (range.partial) 206 else 200
            if (method == "HEAD") { send(output, status, responseHeaders, mediaId = token); return }
            val firstEnd = minOf(range.end, range.start + RangeSource.CHUNK_BYTES - 1)
            val first = try { source.read(range.start, firstEnd) }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { send(output, 502, mediaId = token); return }
            send(output, status, responseHeaders, flush = false, mediaId = token)
            output.write(first)
            output.flush()
            var position = firstEnd + 1
            while (position <= range.end) {
                currentCoroutineContext().ensureActive()
                val end = minOf(range.end, position + RangeSource.CHUNK_BYTES - 1)
                val bytes = try { source.read(position, end) }
                catch (error: CancellationException) { throw error }
                catch (_: Exception) { return } // close a truncated response instead of corrupting the declared entity
                output.write(bytes)
                output.flush()
                position = end + 1
            }
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        listener.close()
        synchronized(connections) { connections.toList() }.forEach { runCatching { it.close() } }
        acceptJob?.cancel()
        synchronized(statuses) { statuses.clear() }
    }

    private fun readLine(input: BufferedInputStream, limit: Int): String? {
        val bytes = ArrayList<Byte>(128)
        while (bytes.size <= limit) {
            val value = input.read()
            if (value < 0) return null
            if (value == 10) {
                if (bytes.lastOrNull() != 13.toByte()) throw IOException("invalid HTTP line ending")
                bytes.removeAt(bytes.lastIndex)
                return bytes.toByteArray().toString(Charsets.ISO_8859_1)
            }
            if (value == 0) throw IOException("invalid HTTP header")
            bytes.add(value.toByte())
        }
        throw IOException("HTTP header exceeds limit")
    }

    private fun send(
        output: BufferedOutputStream,
        status: Int,
        headers: Map<String, String> = emptyMap(),
        flush: Boolean = true,
        mediaId: String? = null,
    ) {
        val reason = when (status) {
            200 -> "OK"; 204 -> "No Content"; 206 -> "Partial Content"; 400 -> "Bad Request"
            403 -> "Forbidden"; 404 -> "Not Found"; 405 -> "Method Not Allowed"
            416 -> "Range Not Satisfiable"; 431 -> "Request Header Fields Too Large"; else -> "Bad Gateway"
        }
        val response = buildString {
            append("HTTP/1.1 $status $reason\r\nConnection: close\r\n")
            if ("Content-Length" !in headers) append("Content-Length: 0\r\n")
            for ((name, value) in headers) append("$name: $value\r\n")
            append("\r\n")
        }
        output.write(response.toByteArray(Charsets.ISO_8859_1))
        if (mediaId != null) recordStatus(mediaId, status)
        if (flush) output.flush()
    }

    companion object { private val PATH = Regex("/minireel-proxy/media/([a-f0-9]{24})\\.mp4") }
}

internal data class LocalMediaHttpStatus(val status: Int, val atMs: Long)

internal class MediaReadLease(val bytes: MediaBytes, private val release: () -> Unit) : AutoCloseable {
    private val closed = AtomicBoolean(false)
    override fun close() { if (closed.compareAndSet(false, true)) release() }
}
