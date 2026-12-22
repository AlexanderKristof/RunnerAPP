package hu.runnerapp

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class Rest(val endAt: Long, val total: Int)

/** Pihenőidő-számláló: pontos ébresztéssel, hogy lezárt képernyőnél is időben rezegjen. */
object RestTimer {
    private val state = MutableStateFlow<Rest?>(null)
    val flow: StateFlow<Rest?> = state

    fun start(ctx: Context, seconds: Int) { set(ctx, Rest(SystemClock.elapsedRealtime() + seconds * 1000L, seconds)) }
    fun add(ctx: Context, seconds: Int) { state.value?.let { set(ctx, Rest(maxOf(SystemClock.elapsedRealtime() + 1000, it.endAt + seconds * 1000L), maxOf(1, it.total + seconds))) } }

    fun stop(ctx: Context) {
        state.value = null
        ctx.getSystemService(AlarmManager::class.java).cancel(intent(ctx))
    }

    private fun set(ctx: Context, r: Rest) {
        state.value = r
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, r.endAt, intent(ctx))
        else am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, r.endAt, intent(ctx))
    }

    private fun intent(ctx: Context) = PendingIntent.getBroadcast(ctx, 1, Intent(ctx, RestReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
}

class RestReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        val v = ctx.getSystemService(Vibrator::class.java)
        val e = VibrationEffect.createWaveform(longArrayOf(0, 350, 150, 350, 150, 600), -1)
        if (Build.VERSION.SDK_INT >= 33) v.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        else @Suppress("DEPRECATION") v.vibrate(e, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build())
    }
}
