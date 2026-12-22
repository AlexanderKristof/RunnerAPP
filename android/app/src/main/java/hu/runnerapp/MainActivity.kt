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
        val app = application as App
        if (app.settings.value.onboarded) app.scope.launch { runCatching { app.health.matchRecent() } }
        setContent { Root(goto = goto) }
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        read(i)
    }

    private fun read(i: Intent) { if (i.getStringExtra("route") == "record") goto.value = "record" }
}
