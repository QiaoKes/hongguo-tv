package rocks.aston.hongguotv.core.network

/** Go url.Values-compatible signing encoding; never re-encode a query after signing. */
object WireEncoding {
    fun query(values: Map<String, List<String>>): String = values.toSortedMap().flatMap { (key, values) -> values.map { escape(key) + "=" + escape(it) } }.joinToString("&")
    fun form(values: Map<String, String>): ByteArray = query(values.mapValues { listOf(it.value) }).toByteArray()
    fun escape(value: String): String = buildString {
        val hex = "0123456789ABCDEF"
        for (b in value.toByteArray()) {
            val n = b.toInt() and 255
            when {
                n in 65..90 || n in 97..122 || n in 48..57 || n == 45 || n == 95 || n == 46 || n == 126 -> append(n.toChar())
                n == 32 -> append('+')
                else -> { append('%'); append(hex[n ushr 4]); append(hex[n and 15]) }
            }
        }
    }
    fun passportXor(value: String): String = NetworkCrypto.hex(value.toByteArray().map { (it.toInt() xor 5).toByte() }.toByteArray())
}
