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
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    protected open fun openDb() = AppDb.open(this)
    /** Tesztben kikapcsolva: háttérmunka és hálózat. */ protected open val background get() = true

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        val db = openDb()
        repo = Repo(this, db, settings)
        sync = SyncClient(db, settings)
        if (background) {
            SyncWorker.schedule(this)
            scope.launch {
                repo.seed()
                sync.sync() // előbb a PC-n történt változások, csak utána a heti karbantartás
                repo.dailyMaintenance()
            }
        }
    }
}
