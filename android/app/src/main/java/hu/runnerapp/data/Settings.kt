package hu.runnerapp.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Prefs(
    val onboarded: Boolean = false, val serverUrl: String = "", val token: String = "", val since: String = "", val lastSync: String = "", val lastSyncError: String = "",
    val voice: Boolean = true, val autoPause: Boolean = true,
    /** Tempófigyelmeztetés tartománya mp/km-ben; 0 = kikapcsolva. */ val paceFast: Int = 0, val paceSlow: Int = 0,
    val theme: String = "auto", val seedVersion: Int = 0, val hcToken: String = "", val autoUpdate: Boolean = true,
)

/** Csak ezen a telefonon élő beállítások (nem szinkronizálódnak). */
class Settings(ctx: Context) {
    private val sp = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val state = MutableStateFlow(read())
    val flow: StateFlow<Prefs> = state
    val value get() = state.value

    init {
        // új szinkronizált tábla érkezett: egyszer mindent újra elkérünk a PC-től, mert a régi változat kihagyta a sorait
        if (sp.getInt("tables", 0) != SYNC_TABLES.size) { update { it.copy(since = "") }; sp.edit { putInt("tables", SYNC_TABLES.size) } }
    }

    private fun read() = Prefs().let { d ->
        Prefs(
            sp.getBoolean("onboarded", false), sp.getString("serverUrl", "")!!, sp.getString("token", "")!!, sp.getString("since", "")!!, sp.getString("lastSync", "")!!, sp.getString("lastSyncError", "")!!,
            sp.getBoolean("voice", true), sp.getBoolean("autoPause", true), sp.getInt("paceFast", 0), sp.getInt("paceSlow", 0),
            sp.getString("theme", "auto")!!, sp.getInt("seedVersion", 0), sp.getString("hcToken", "")!!, sp.getBoolean("autoUpdate", true),
        )
    }

    @Synchronized fun update(f: (Prefs) -> Prefs) {
        val p = f(state.value)
        sp.edit {
            putBoolean("onboarded", p.onboarded); putString("serverUrl", p.serverUrl); putString("token", p.token); putString("since", p.since)
            putString("lastSync", p.lastSync); putString("lastSyncError", p.lastSyncError); remove("aiKey"); remove("aiModel")
            putBoolean("voice", p.voice); putBoolean("autoPause", p.autoPause); putInt("paceFast", p.paceFast); putInt("paceSlow", p.paceSlow)
            putString("theme", p.theme); putInt("seedVersion", p.seedVersion); putString("hcToken", p.hcToken); putBoolean("autoUpdate", p.autoUpdate)
        }
        state.value = p
    }
}
