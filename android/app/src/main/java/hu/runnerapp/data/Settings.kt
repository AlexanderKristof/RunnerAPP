package hu.runnerapp.data

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class Prefs(
    val onboarded: Boolean = false, val serverUrl: String = "", val token: String = "", val since: String = "", val lastSync: String = "", val lastSyncError: String = "",
    val voice: Boolean = true, val autoPause: Boolean = true,
    /** Tempófigyelmeztetés tartománya mp/km-ben; 0 = kikapcsolva. */ val paceFast: Int = 0, val paceSlow: Int = 0,
    val theme: String = "dark", val seedVersion: Int = 0, val hcToken: String = "", val autoUpdate: Boolean = true,
    /** Színvilág kódja (themes.json) vagy "system": a telefon háttérképének színei. */ val scheme: String = "blue_purple",
    /** Ennyi naponál régebbi futások részletes adata törlődik erről a telefonról; 0: soha. */ val keepDays: Int = 30,
    /** A PC adatbázisának száma: ha más, ott visszaállítás történt, és mindent újra el kell küldeni. */ val dbSerial: Long = 0,
    val notifyRun: Boolean = true, val notifyAsk: Boolean = true, val notifyWeek: Boolean = true, /** Napi kérdés ideje percben. */ val notifyAt: Int = 8 * 60,
    /** Utoljára kiküldött értesítések: fajta=kulcs sorok. */ val told: String = "", val choresOn: String = "", /** Becsukott profilkártyák. */ val folded: String = "zones,fit,days,gear",
    /** Emlékeztetők JSON-ban; üres: az alapkészlet. */ val alarms: String = "", /** watch, phone vagy sound */ val alarmMode: String = "watch", val alarmStrong: Boolean = true,
    /** A PC összes címe, soronként egy; ha az egyik nem él, a többit is megpróbáljuk. */ val serverUrls: String = "", /** A legutóbbi próbálkozás nem érte el a PC-t. */ val offline: Boolean = false,
    /** Asszisztens: fülhallgatón beszéljen-e; hangszórón: "" (még nem kérdeztük), yes, no; a beszéd hangereje százalékban. */ val talkHead: Boolean = true, val talkLoud: String = "", val talkVol: Int = 60, /** A beszéd sebessége százalékban. */ val talkSpeed: Int = 85,
    /** Reggeli köszöntés: ebben az időben figyeli az ébredést (perc éjféltől); szólhat-e hangszórón, és némított telefonon is. */
    val morning: Boolean = true, val morningFrom: Int = 6 * 60, val morningTo: Int = 11 * 60, val morningLoud: Boolean = true, val morningMuted: Boolean = true,
    /** „Figyelsz” szóra induló asszisztens; zárolt telefonon is; válasz hangszórón, némítva is; a saját kiejtésed alakjai. */
    val wake: Boolean = false, val wakeLocked: Boolean = false, val wakeLoud: Boolean = false, val wakeWords: String = "", /** Internet nélküli beszédfelismerő. */ val earLocal: Boolean = false,
    /** Az utolsó ismert, kb. 10 km-re kerekített hely az időjáráshoz: "szélesség,hosszúság". */ val spot: String = "",
    /** Futó futópados mérés: a szalag sebességének állításai (lásd Belt); az utoljára beállított sebesség. */ val belt: String = "", val beltKmh: String = "10",
    /** Az otthon helye ("szélesség,hosszúság"); ha meg van adva, a reggeli köszöntés csak ott szólal meg. */ val home: String = "",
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
        // az 1.1.0 új kinézete egyszer sötétre vált, utána a választás marad
        if (sp.getInt("look", 0) < 1) { update { it.copy(theme = "dark") }; sp.edit { putInt("look", 1) } }
    }

    private fun read() = Prefs().let { d ->
        Prefs(
            sp.getBoolean("onboarded", false), sp.getString("serverUrl", "")!!, sp.getString("token", "")!!, sp.getString("since", "")!!, sp.getString("lastSync", "")!!, sp.getString("lastSyncError", "")!!,
            sp.getBoolean("voice", true), sp.getBoolean("autoPause", true), sp.getInt("paceFast", 0), sp.getInt("paceSlow", 0),
            sp.getString("theme", d.theme)!!, sp.getInt("seedVersion", 0), sp.getString("hcToken", "")!!, sp.getBoolean("autoUpdate", true),
            sp.getString("scheme", d.scheme)!!, sp.getInt("keepDays", d.keepDays), sp.getLong("dbSerial", 0), sp.getBoolean("notifyRun", true), sp.getBoolean("notifyAsk", true), sp.getBoolean("notifyWeek", true), sp.getInt("notifyAt", d.notifyAt),
            sp.getString("told", "")!!, sp.getString("choresOn", "")!!, sp.getString("folded", d.folded)!!, sp.getString("alarms", "")!!, sp.getString("alarmMode", d.alarmMode)!!, sp.getBoolean("alarmStrong", true), sp.getString("serverUrls", "")!!, sp.getBoolean("offline", false),
            sp.getBoolean("talkHead", true), sp.getString("talkLoud", "")!!, sp.getInt("talkVol", d.talkVol), sp.getInt("talkSpeed", d.talkSpeed),
            sp.getBoolean("morning", true), sp.getInt("morningFrom", d.morningFrom), sp.getInt("morningTo", d.morningTo), sp.getBoolean("morningLoud", true), sp.getBoolean("morningMuted", true),
            sp.getBoolean("wake", false), sp.getBoolean("wakeLocked", false), sp.getBoolean("wakeLoud", false), sp.getString("wakeWords", "")!!, sp.getBoolean("earLocal", false), sp.getString("spot", "")!!, sp.getString("belt", "")!!, sp.getString("beltKmh", d.beltKmh)!!, sp.getString("home", "")!!,
        )
    }

    @Synchronized fun update(f: (Prefs) -> Prefs) {
        val p = f(state.value)
        sp.edit {
            putBoolean("onboarded", p.onboarded); putString("serverUrl", p.serverUrl); putString("token", p.token); putString("since", p.since)
            putString("lastSync", p.lastSync); putString("lastSyncError", p.lastSyncError); remove("aiKey"); remove("aiModel")
            putBoolean("voice", p.voice); putBoolean("autoPause", p.autoPause); putInt("paceFast", p.paceFast); putInt("paceSlow", p.paceSlow)
            putString("theme", p.theme); putInt("seedVersion", p.seedVersion); putString("hcToken", p.hcToken); putBoolean("autoUpdate", p.autoUpdate)
            putString("scheme", p.scheme); putInt("keepDays", p.keepDays); putLong("dbSerial", p.dbSerial); putBoolean("notifyRun", p.notifyRun); putBoolean("notifyAsk", p.notifyAsk); putBoolean("notifyWeek", p.notifyWeek); putInt("notifyAt", p.notifyAt)
            putString("told", p.told); putString("choresOn", p.choresOn); putString("folded", p.folded); putString("alarms", p.alarms); putString("alarmMode", p.alarmMode); putBoolean("alarmStrong", p.alarmStrong); putString("serverUrls", p.serverUrls); putBoolean("offline", p.offline)
            putBoolean("talkHead", p.talkHead); putString("talkLoud", p.talkLoud); putInt("talkVol", p.talkVol); putInt("talkSpeed", p.talkSpeed)
            putBoolean("morning", p.morning); putInt("morningFrom", p.morningFrom); putInt("morningTo", p.morningTo); putBoolean("morningLoud", p.morningLoud); putBoolean("morningMuted", p.morningMuted); putString("spot", p.spot)
            putBoolean("wake", p.wake); putBoolean("wakeLocked", p.wakeLocked); putBoolean("wakeLoud", p.wakeLoud); putString("wakeWords", p.wakeWords); putBoolean("earLocal", p.earLocal); putString("belt", p.belt); putString("beltKmh", p.beltKmh); putString("home", p.home)
        }
        state.value = p
    }
}
