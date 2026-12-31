package io.github.vooft.calencue.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Desktop consent flow: opens the system browser and receives Google's redirect on a temporary
 * `http://127.0.0.1:<port>` listener, as Google prescribes for installed desktop apps.
 */
class LoopbackAuthBrowser(
    private val openBrowser: (url: String) -> Unit = ::openInSystemBrowser,
    private val timeout: Duration = 5.minutes,
) : AuthBrowser {
    override suspend fun authorise(authUrl: (redirectUri: String) -> String): AuthRedirect? = withContext(Dispatchers.IO) {
        ServerSocket(0, BACKLOG, InetAddress.getByName(LOOPBACK)).use { server ->
            val redirectUri = "http://$LOOPBACK:${server.localPort}"
            // A short accept timeout keeps the loop responsive to cancellation and to the overall timeout.
            server.soTimeout = ACCEPT_POLL_MS
            openBrowser(authUrl(redirectUri))

            val deadline = TimeSource.Monotonic.markNow() + timeout
            while (deadline.hasNotPassedNow()) {
                ensureActive()
                val socket = try {
                    server.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                }
                val path = socket.use { handle(it) }
                if (path != null) return@withContext AuthRedirect(redirectUri, redirectUri + path)
            }
            null
        }
    }

    /** Answers one browser request. Returns its path if it is the OAuth redirect, `null` for anything else. */
    private fun handle(socket: Socket): String? = try {
        socket.soTimeout = READ_TIMEOUT_MS
        val requestLine = socket.getInputStream().bufferedReader().readLine().orEmpty()
        val path = requestLine.split(' ').getOrNull(1).orEmpty()
        val query = path.substringAfter('?', "")
        val isRedirect = query.split('&').any { it.startsWith("code=") || it.startsWith("error=") }
        val response = if (isRedirect) httpResponse("200 OK", DONE_PAGE) else httpResponse("404 Not Found", "")
        socket.getOutputStream().apply {
            write(response)
            flush()
        }
        path.takeIf { isRedirect }
    } catch (_: IOException) {
        null
    }

    private fun httpResponse(status: String, body: String): ByteArray {
        val bytes = body.toByteArray()
        val head = "HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
        return head.toByteArray() + bytes
    }

    private companion object {
        const val LOOPBACK = "127.0.0.1"
        const val BACKLOG = 5
        const val ACCEPT_POLL_MS = 500
        const val READ_TIMEOUT_MS = 5_000
        const val DONE_PAGE =
            "<!doctype html><html><head><meta charset=\"utf-8\"><title>CalenCue</title></head>" +
                "<body style=\"font-family: sans-serif; text-align: center; margin-top: 4em\">" +
                "<h2>CalenCue</h2><p>Sign-in finished. You can close this tab and return to the app.</p></body></html>"
    }
}

/** Opens [url] in the user's default browser. */
fun openInSystemBrowser(url: String) {
    if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
        Desktop.getDesktop().browse(URI(url))
    } else {
        // Typically Linux without a java.awt.Desktop integration.
        ProcessBuilder("xdg-open", url).start()
    }
}
