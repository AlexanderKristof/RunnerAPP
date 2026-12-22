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
    val health by lazy { hu.runnerapp.health.Health(this, repo) { recorder.flow.value.state != hu.runnerapp.track.RecState.IDLE || recorder.interrupted } }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    protected open fun openDb() = AppDb.open(this)
    /** Tesztben kikapcsolva: háttérmunka és hálózat. */ protected open val background get() = true

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        val db = openDb()
        repo = Repo(this, db, settings)
        sync = SyncClient(db, settings)
        recorder = hu.runnerapp.track.Recorder(this, repo, settings)
        if (background) {
            SyncWorker.schedule(this)
            hu.runnerapp.health.HrWorker.hourly(this)
            if (updater.enabled) { UpdateWorker.schedule(this); scope.launch { if (settings.value.autoUpdate) updater.find(true) } }
            scope.launch {
                repo.seed()
                launch { repo.dao.overrides().collect { repo.applyConfig(it) } }
                sync.sync() // előbb a PC-n történt változások, csak utána a heti karbantartás
                runCatching { health.refresh() }
                repo.upgradeReports()
                repo.dailyMaintenance()
                sync.sync()
            }
        }
    }
}
