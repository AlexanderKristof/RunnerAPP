package hu.runnerapp

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities

/** A próbatelefon hálózata: Wi-Fi vagy semmi; a Tailscale (VPN) mindkét esetben be van kapcsolva. */
fun setNetwork(ctx: Context, wifi: Boolean) {
    val m = ctx.getSystemService(ConnectivityManager::class.java)
    fun caps(vararg c: Int) = ShadowNetworkCapabilities.newInstance().also { n -> shadowOf(n).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN); c.forEach { shadowOf(n).addCapability(it) } }
    shadowOf(m).clearAllNetworks()
    val vpn = org.robolectric.shadows.ShadowNetwork.newInstance(7); val net = org.robolectric.shadows.ShadowNetwork.newInstance(8)
    shadowOf(m).addNetwork(vpn, null); shadowOf(m).setNetworkCapabilities(vpn, caps(NetworkCapabilities.NET_CAPABILITY_INTERNET))
    if (wifi) { shadowOf(m).addNetwork(net, null); shadowOf(m).setNetworkCapabilities(net, caps(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) }
}
