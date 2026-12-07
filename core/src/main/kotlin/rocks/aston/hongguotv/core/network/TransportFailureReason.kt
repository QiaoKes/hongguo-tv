package rocks.aston.hongguotv.core.network

import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import rocks.aston.hongguotv.core.model.AppException
import rocks.aston.hongguotv.core.model.NetworkReason

/** Reads typed causes only. Error text can contain secrets and is never inspected. */
fun transportFailureReason(error: Throwable?): NetworkReason? {
    val causes = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }.take(8).toList()
    causes.filterIsInstance<NetworkException>().firstNotNullOfOrNull { it.networkReason }?.let { return it }
    causes.filterIsInstance<AppException>().firstNotNullOfOrNull { it.failure.networkReason }?.let { return it }
    return when {
        causes.any { it is SSLException || it is NetworkException && it.kind == NetworkFailure.TLS } -> NetworkReason.TLS
        causes.any { it is UnknownHostException } -> NetworkReason.DNS
        causes.any { it is SocketTimeoutException || it is InterruptedIOException || it is NetworkException && it.kind == NetworkFailure.TIMEOUT } -> NetworkReason.TIMEOUT
        causes.any { it is NoRouteToHostException } -> NetworkReason.UNREACHABLE
        causes.any { it is ConnectException } -> NetworkReason.REFUSED
        causes.any { it is IOException || it is NetworkException && it.kind == NetworkFailure.CONNECTION } -> NetworkReason.CONNECTION
        else -> null
    }
}
