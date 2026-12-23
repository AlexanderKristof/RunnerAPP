package hu.runnerapp.data

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import hu.runnerapp.App
import hu.runnerapp.ui.Speech
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Mikor szólalhat meg az app: fülhallgatón igen, hangszórón csak ha megengedték. A szöveg mindig látszik is. */
object Talk {
    private val HEAD = setOf(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLE_HEADSET)

    /** Fülhallgató vagy fejhallgató csatlakozik. */
    fun head(ctx: Context) = ctx.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in HEAD }

    fun may(ctx: Context, p: Prefs) = if (head(ctx)) p.talkHead else p.talkLoud == "yes" && ctx.getSystemService(AudioManager::class.java).ringerMode == AudioManager.RINGER_MODE_NORMAL

    /** Emlékeztető felolvasása a háttérből; a rendszer csak néhány másodpercet ad rá. */
    suspend fun remind(app: App, text: String) {
        if (!may(app, app.settings.value)) return
        val s = withContext(Dispatchers.Main) { Speech(app) }
        try { val end = CompletableDeferred<Unit>(); s.say("Emlékeztető. $text", app.settings.value.talkVol / 100f) { end.complete(Unit) }; withTimeoutOrNull(8000) { end.await() } } finally { s.close() }
    }
}
