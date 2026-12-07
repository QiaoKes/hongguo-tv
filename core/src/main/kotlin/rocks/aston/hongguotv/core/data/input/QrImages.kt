package rocks.aston.hongguotv.core.data.input

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

/** PNG encoding stays JVM-testable; no Activity, Bitmap or shared media decoder is needed. */
object QrImages {
    fun encode(value: String, size: Int = 280): String {
        require(value.isNotEmpty() && size in 32..2048)
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size,
            mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.CHARACTER_SET to "UTF-8"))
        val output = ByteArrayOutputStream()
        val png = DataOutputStream(output)
        png.write(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))
        fun chunk(type: String, bytes: ByteArray) {
            val label = type.toByteArray(Charsets.US_ASCII)
            png.writeInt(bytes.size); png.write(label); png.write(bytes)
            png.writeInt(CRC32().apply { update(label); update(bytes) }.value.toInt())
        }
        val header = ByteArrayOutputStream().also { stream -> DataOutputStream(stream).apply {
            writeInt(size); writeInt(size); write(byteArrayOf(8, 0, 0, 0, 0))
        } }.toByteArray()
        chunk("IHDR", header)
        val compressed = ByteArrayOutputStream()
        DeflaterOutputStream(compressed).use { stream ->
            for (y in 0 until size) { stream.write(0); for (x in 0 until size) stream.write(if (matrix[x, y]) 0 else 255) }
        }
        chunk("IDAT", compressed.toByteArray()); chunk("IEND", byteArrayOf())
        return "data:image/png;base64," + Base64.getEncoder().encodeToString(output.toByteArray())
    }
}
