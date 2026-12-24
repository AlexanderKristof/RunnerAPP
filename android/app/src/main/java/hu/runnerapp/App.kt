package hu.runnerapp

import android.app.Application
import hu.runnerapp.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

open class App : Application() {
    lateinit var settings: Settings; private set
    lateinit var repo: Repo; private set
    lateinit var sync: SyncClient; private set
    lateinit var recorder: hu.runnerapp.track.Recorder; private set
    val updater by lazy { Updater(this) }
    val health by lazy { hu.runnerapp.health.Health(this, repo) { recorder.flow.value.state != hu.runnerapp.track.RecState.IDLE || recorder.interrupted || settings.value.belt.isNotEmpty() } }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Igen válasz a „Ma futsz?” értesítésre: a Ma oldal nyissa meg az időjárást. */ val askRun = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Hány képernyőnk látszik most. */ @Volatile var visible = 0; private set

    /** Naponta egyszer: heti karbantartás és a régi részletes adatok törlése a beállítás szerint. */
    suspend fun chores() {
        repo.dailyMaintenance()
        if (settings.value.choresOn != today()) { repo.purgeDetails(settings.value.keepDays); settings.update { it.copy(choresOn = today()) } }
    }

    /** Az értesítések újraütemezése, például új időpontnál. */ fun remind() { if (background) { Reminders.schedule(this, settings.value); Alarms.schedule(this, settings.value) } }

    protected open fun openDb() = AppDb.open(this)
    /** Tesztben kikapcsolva: háttérmunka és hálózat. */ protected open val background get() = true

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        val db = openDb()
        repo = Repo(this, db, settings)
        Voice.check(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: android.app.Activity) { visible++ }
            override fun onActivityStopped(a: android.app.Activity) { visible-- }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = Unit
            override fun onActivityResumed(a: android.app.Activity) = Unit
            override fun onActivityPaused(a: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) = Unit
            override fun onActivityDestroyed(a: android.app.Activity) = Unit
        })
        sync = SyncClient(db, settings) { hasNetwork(this) }
        recorder = hu.runnerapp.track.Recorder(this, repo, settings)
        if (background) {
            SyncWorker.schedule(this)
            hu.runnerapp.health.HrWorker.hourly(this)
            // KEEP: ha épp az értesítés ébresztette az appot, nem szabad újraütemezni
            Reminders.schedule(this, settings.value, androidx.work.ExistingWorkPolicy.KEEP)
            Alarms.schedule(this, settings.value); VoiceWorker.schedule(this)
            if (updater.enabled) { UpdateWorker.schedule(this); scope.launch { if (settings.value.autoUpdate) updater.find(true) } }
            scope.launch {
                repo.seed()
                launch { repo.dao.overrides().collect { repo.applyConfig(it) } }
                sync.sync() // előbb a PC-n történt változások, csak utána a heti karbantartás
                runCatching { health.refresh() }
                repo.upgradeReports()
                sync.sync() // a részletes adat csak feltöltés után törölhető
                chores()
                sync.sync()
            }
        }
    }
}
