package hu.runnerapp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import hu.runnerapp.ui.Root
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val goto = mutableStateOf<String?>(null)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (s == null) read(intent)
        enableEdgeToEdge()
        setContent { Root(goto = goto) }
    }

    /** Minden megnyitáskor friss óraadatok. */
    override fun onStart() {
        super.onStart()
        val app = application as App
        if (app.settings.value.onboarded) app.scope.launch { app.health.refresh(3); app.sync.syncIfOld() }
        hu.runnerapp.data.Wake.start(app)
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        read(i)
    }

    private fun read(i: Intent) {
        val r = i.getStringExtra("route") ?: return
        if (r in setOf("record", "today", "runtoday", "food") || r.startsWith("report/") || r.startsWith("run/") || r.startsWith("meal_voice") || r == "settings") goto.value = r
        i.getIntExtra("note", 0).takeIf { it > 0 }?.let { androidx.core.app.NotificationManagerCompat.from(this).cancel(it) }
    }
}
