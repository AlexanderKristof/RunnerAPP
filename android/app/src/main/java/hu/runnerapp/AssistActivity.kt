package hu.runnerapp

import android.app.PendingIntent
import android.app.NotificationManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.TileService
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import hu.runnerapp.data.Alarms
import hu.runnerapp.ui.AppTheme
import hu.runnerapp.ui.AssistScreen
import hu.runnerapp.ui.BigButton

/** Az asszisztens felugró kártyája: oldalgombról, a gyorsbeállításokból, a fülhallgató gombjáról vagy az appból nyílik, zárolt telefonon nem. */
class AssistActivity : ComponentActivity() {
    /** Minden hívás újra hallgatni kezd. */ private val calls = mutableIntStateOf(0)

    override fun onCreate(s: Bundle?) {
        super.onCreate(s); enableEdgeToEdge()
        if (s == null) calls.intValue = 1
        val app = application as App
        if (!app.settings.value.onboarded) { startActivity(Intent(this, MainActivity::class.java)); finish(); return }
        setContent { val p by app.settings.flow.collectAsState(); AppTheme(p.theme, p.scheme) { AssistScreen(calls.intValue, ::finish) { r -> startActivity(Intent(this, MainActivity::class.java).putExtra("route", r)); finish() } } }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); calls.intValue++ }
    // amíg ez a kártya nyitva van, a mikrofon ezé
    override fun onStart() { super.onStart(); hu.runnerapp.data.Wake.hold("assist", true) }
    override fun onStop() { super.onStop(); hu.runnerapp.data.Wake.hold("assist", false) }
}

/** Csengő ébresztő teljes képernyőn, zárolt telefonon is. */
class RingActivity : ComponentActivity() {
    override fun onCreate(s: Bundle?) {
        super.onCreate(s); enableEdgeToEdge()
        val app = application as App; val id = intent.getStringExtra("id").orEmpty(); val note = intent.getIntExtra("note", 0); val text = intent.getStringExtra("text").orEmpty()
        fun end(what: String) { Alarms.answer(app, id, note, what); finish() }
        setContent { val p by app.settings.flow.collectAsState(); AppTheme(p.theme, p.scheme) { 
            // ha az értesítésből már leállították, ez a képernyő se maradjon itt
            LaunchedEffect(Unit) { val nm = getSystemService(NotificationManager::class.java); do kotlinx.coroutines.delay(1500) while (nm.activeNotifications.any { it.id == note }); finish() }
            RingScreen(text, { end(Alarms.DONE) }) { end(Alarms.LATER) }
        } }
    }
}

@Composable
fun RingScreen(text: String, stop: () -> Unit, later: () -> Unit) = Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
    var now by remember { mutableStateOf(java.time.LocalTime.now()) }; LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1000); now = java.time.LocalTime.now() } }
    Column(Modifier.safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        Text("%02d:%02d".format(now.hour, now.minute), style = MaterialTheme.typography.displayLarge)
        Text(text, style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(24.dp))
        BigButton("Leállítás", onClick = stop); BigButton("10 perc múlva", tonal = true, onClick = later)
    }
}

/** Gomb a gyorsbeállítások között. */
class AssistTile : TileService() {
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() = unlockAndRun {
        val i = Intent(this, AssistActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 73, i, PendingIntent.FLAG_IMMUTABLE)) else @Suppress("DEPRECATION") startActivityAndCollapse(i)
    }
}
