package io.github.antocanza.iptvreceiver.data

import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.cert.CertificateException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CancellationException
import javax.net.ssl.SSLException

/** Credential-bearing addresses remain in memory and must never appear in diagnostics. */
class LiveManifestSession(internal val originUrl: String) {
    private val firstPlaylistSeen = AtomicBoolean(false)
    @Volatile private var currentUrl: String? = null

    internal fun parsed(url: String, isMediaPlaylist: Boolean) {
        // A master playlist can have several independent variants; never collapse those URLs.
        if (firstPlaylistSeen.compareAndSet(false, true) && isMediaPlaylist) currentUrl = url
    }

    internal fun resolve(requestedUrl: String): String = currentUrl ?: requestedUrl
    internal fun canRefresh(failedUrl: String): Boolean = failedUrl == currentUrl && failedUrl != originUrl

    // Only the redirected address of a direct playlist can expire. Never retry a
    // cancelled operation, rejected account or certificate error as a new session.
    internal fun shouldRenew(url: String, error: Throwable, status: Int?): Boolean {
        if (!canRefresh(url) || Thread.currentThread().isInterrupted) return false
        var networkFailure = false
        for (cause in generateSequence(error) { it.cause }) {
            when (cause) {
                is SocketTimeoutException, is SocketException, is UnknownHostException, is EOFException -> networkFailure = true
                is SSLException, is CertificateException, is InterruptedException, is InterruptedIOException,
                is CancellationException, is InvalidStreamSchemeException -> return false
            }
        }
        return if (status == null) networkFailure else status == 509
    }

    internal fun refreshed(resolvedUrl: String) { if (currentUrl != null) currentUrl = resolvedUrl }
    override fun toString(): String = "LiveManifestSession([redacted])"
}
