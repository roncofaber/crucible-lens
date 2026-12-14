package crucible.lens.platform

import crucible.lens.data.model.CrucibleResource
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import platform.Foundation.NSURL
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UIKit.UIPasteboard
import platform.UIKit.popoverPresentationController

actual fun copyToClipboard(context: PlatformContext, text: String, label: String) {
    UIPasteboard.generalPasteboard.string = text
    ToastBus.post("$label copied")
}

actual fun openUrl(context: PlatformContext, url: String) {
    val nsUrl = NSURL.URLWithString(url) ?: return
    UIApplication.sharedApplication.openURL(nsUrl, emptyMap<Any?, Any?>(), null)
}

actual fun openInBrowser(context: PlatformContext, url: String) = openUrl(context, url)

actual fun openSignInPage(context: PlatformContext, url: String) = openUrl(context, url)

actual fun openAppSettings(context: PlatformContext) = openUrl(context, UIApplicationOpenSettingsURLString)

actual fun shareText(context: PlatformContext, text: String, subject: String) {
    val items = listOf(text)
    val controller = UIActivityViewController(activityItems = items, applicationActivities = null)
    var presenter = UIApplication.sharedApplication.keyWindow?.rootViewController ?: return
    while (true) {
        val next = presenter.presentedViewController ?: break
        presenter = next
    }
    controller.popoverPresentationController?.sourceView = presenter.view
    presenter.presentViewController(controller, animated = true, completion = null)
}

actual fun showToast(context: PlatformContext, message: String) {
    // iOS has no native Toast - posted to ToastBus, rendered by ToastHost in NavGraph
    ToastBus.post(message)
}

actual fun currentIsoDateTime(): String {
    val now = Clock.System.now()
    return now.toLocalDateTime(TimeZone.currentSystemDefault()).toString()
}

actual fun shareResource(
    context: PlatformContext,
    resource: CrucibleResource,
    shareText: String,
    subject: String,
    darkTheme: Boolean,
    bannerColorValue: Long
) = shareText(context, shareText, subject)
