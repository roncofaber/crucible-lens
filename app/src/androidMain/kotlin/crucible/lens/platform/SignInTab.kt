package crucible.lens.platform

import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import android.content.Intent
import androidx.browser.auth.AuthTabIntent
import androidx.browser.customtabs.CustomTabsClient
import androidx.core.net.toUri
import crucible.lens.data.auth.OAUTH_REDIRECT_URI
import crucible.lens.data.auth.OAuthCallbackHandler
import java.lang.ref.WeakReference

object SignInTab {
    private var launcher: ActivityResultLauncher<Intent>? = null
    private var activity = WeakReference<Activity>(null)
    private var pendingUrl: String? = null

    fun register(activity: ComponentActivity) {
        this.activity = WeakReference(activity)
        launcher = AuthTabIntent.registerActivityResultLauncher(activity) { result ->
            val url = pendingUrl
            when (result.resultCode) {
                AuthTabIntent.RESULT_OK -> result.resultUri?.toString()?.let(OAuthCallbackHandler::handle)
                AuthTabIntent.RESULT_VERIFICATION_FAILED, AuthTabIntent.RESULT_VERIFICATION_TIMED_OUT ->
                    this.activity.get()?.let { if (url != null) openInBrowser(it, url) }
            }
        }
    }

    fun open(context: PlatformContext, url: String) {
        val launcher = launcher
        val browser = CustomTabsClient.getPackageName(context, null)
        if (launcher == null || activity.get() == null || browser == null || !CustomTabsClient.isAuthTabSupported(context, browser)) {
            openInBrowser(context, url)
            return
        }
        pendingUrl = url
        val redirect = (url.toUri().getQueryParameter("redirect_uri") ?: OAUTH_REDIRECT_URI).toUri()
        AuthTabIntent.Builder().build().apply { intent.setPackage(browser) }
            .launch(launcher, url.toUri(), checkNotNull(redirect.host), checkNotNull(redirect.path))
    }
}

actual fun openSignInPage(context: PlatformContext, url: String) = SignInTab.open(context, url)
