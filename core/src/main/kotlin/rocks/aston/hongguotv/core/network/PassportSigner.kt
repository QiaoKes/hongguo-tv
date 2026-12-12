package rocks.aston.hongguotv.core.network

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale

class PassportSigner(private val random: (Int) -> ByteArray = NetworkCrypto::random) {
    data class SignedRequest(val query: String, val headers: Map<String, String>) {
        override fun toString(): String = "SignedRequest(redacted=true)"
    }
    fun sign(query: Map<String, List<String>>, body: ByteArray, stampMs: Long, deviceId: String, version: String = "7.3.5.32", international: Boolean = false): SignedRequest {
        val tuned = PassportPrimitives.tune(query, body, stampMs)
        val ts = (stampMs / 1000).toInt()
        val headers = linkedMapOf("X-Khronos" to Integer.toUnsignedString(ts), "X-SS-Req-Ticket" to tuned.ticket)
        if (international) {
            val bytes = random(14).also { require(it.size == 14) }
            val nonce = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).short.toInt() and 65535
            val helios = ByteBuffer.wrap(bytes, 2, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val trace = stampMs.toInt().toUInt().toString(16).padStart(8, '0') + "10" + NetworkCrypto.hex(bytes.copyOfRange(6, 14))
            headers["X-Argus"] = Base64.getEncoder().encodeToString(PassportPrimitives.le(ts))
            headers["X-Ladon"] = Base64.getEncoder().encodeToString(ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(ts).array())
            headers["X-Helios"] = PassportPrimitives.helios(ts, helios)
            headers["X-Gorgon"] = PassportPrimitives.gorgon(tuned.raw, body, ts, nonce, true)
            headers["X-TT-Trace-Id"] = "00-$trace-${trace.take(16)}-01"
        } else {
            val bytes = random(16).also { require(it.size == 16) }
            val n = IntArray(4) { ByteBuffer.wrap(bytes, it * 4, 4).order(ByteOrder.LITTLE_ENDIAN).int }
            headers["X-Helios"] = PassportPrimitives.helios(ts, n[3])
            headers["X-Medusa"] = PassportPrimitives.medusa(tuned.raw, ts, n[0], n[1], n[2], deviceId, tuned.branch, version)
            headers["X-Gorgon"] = PassportPrimitives.gorgon(tuned.raw, body, ts, n[0] and 65535)
        }
        if (body.isNotEmpty()) headers["X-SS-STUB"] = NetworkCrypto.hex(tuned.branch.bodyHash).uppercase(Locale.ROOT)
        return SignedRequest(tuned.raw, headers.toMap())
    }
}
