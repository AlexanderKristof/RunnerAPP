package hu.runnerapp.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.*
import androidx.compose.runtime.*

@Composable
fun TodayScreen() {
    val nav = LocalNav.current
    var menu by remember { mutableStateOf(false) }
    Screen("Ma", false, actions = {
        IconButton({ menu = true }) { Icon(Icons.Rounded.Person, "Profil és beállítások") }
        DropdownMenu(menu, { menu = false }) {
            listOf("profile" to "Profil", "goals" to "Célok", "settings" to "Beállítások").forEach { (r, l) -> DropdownMenuItem({ Text(l) }, { menu = false; nav.navigate(r) }) }
        }
    }) {}
}
