package dev.pclink.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * The Tailscale app on this phone (0.9.9). PC Link never runs a VPN itself: it asks the official Tailscale app to
 * connect or disconnect (the broadcasts its IPNReceiver takes), and opens it for sign-in or when it does not answer.
 */
object TailscaleApp {
    const val PACKAGE = "com.tailscale.ipn"
    private const val RECEIVER = "com.tailscale.ipn.IPNReceiver"

    fun installed(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(PACKAGE, 0); true }.getOrDefault(false)

    /** Opens Tailscale (to sign in, or to switch the VPN by hand). False when it is not installed. */
    fun open(context: Context): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(PACKAGE) ?: return false
        context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }

    fun install(context: Context) {
        val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(store) } catch (_: ActivityNotFoundException) {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$PACKAGE"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Asks Tailscale to turn its VPN on or off. Tailscale may ignore it (not running, first consent): the screen checks. */
    fun setVpn(context: Context, on: Boolean) {
        val action = if (on) "com.tailscale.ipn.CONNECT_VPN" else "com.tailscale.ipn.DISCONNECT_VPN"
        runCatching { context.sendBroadcast(Intent(action).setClassName(PACKAGE, RECEIVER)) }
    }
}
