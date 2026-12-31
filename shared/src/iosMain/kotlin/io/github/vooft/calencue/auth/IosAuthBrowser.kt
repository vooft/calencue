package io.github.vooft.calencue.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AuthenticationServices.ASPresentationAnchor
import platform.AuthenticationServices.ASWebAuthenticationPresentationContextProvidingProtocol
import platform.AuthenticationServices.ASWebAuthenticationSession
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.darwin.NSObject
import kotlin.coroutines.resume

/**
 * iOS consent flow in the system's web authentication sheet. Google redirects to the client's
 * reversed-id URL scheme, which the sheet intercepts; no URL scheme has to be registered in Info.plist.
 */
class IosAuthBrowser(clientId: String) : AuthBrowser {
    private val scheme = reversedClientIdScheme(clientId)
    private val redirectUri = "$scheme:/oauth2redirect"
    private val presentationContext = PresentationContext()

    /** The system only keeps the sheet alive while the session object is referenced. */
    private var session: ASWebAuthenticationSession? = null

    override suspend fun authorise(authUrl: (redirectUri: String) -> String): AuthRedirect? = withContext(Dispatchers.Main) {
        val url = checkNotNull(NSURL.URLWithString(authUrl(redirectUri))) { "The authorisation URL is not valid" }
        suspendCancellableCoroutine { continuation ->
            val started = ASWebAuthenticationSession(uRL = url, callbackURLScheme = scheme) { callbackUrl, _ ->
                session = null
                // A missing URL means the user dismissed the sheet.
                if (continuation.isActive) continuation.resume(callbackUrl?.absoluteString?.let { AuthRedirect(redirectUri, it) })
            }
            started.presentationContextProvider = presentationContext
            // Sharing cookies with Safari lets an existing Google session be reused.
            started.prefersEphemeralWebBrowserSession = false
            session = started
            continuation.invokeOnCancellation {
                started.cancel()
                session = null
            }
            if (!started.start()) {
                session = null
                if (continuation.isActive) continuation.resume(null)
            }
        }
    }
}

private class PresentationContext : NSObject(), ASWebAuthenticationPresentationContextProvidingProtocol {
    override fun presentationAnchorForWebAuthenticationSession(session: ASWebAuthenticationSession): ASPresentationAnchor {
        val windows = UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .flatMap { scene -> scene.windows.filterIsInstance<UIWindow>() }
        return windows.firstOrNull { it.isKeyWindow() } ?: windows.firstOrNull() ?: UIWindow()
    }
}
