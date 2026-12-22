package hu.runnerapp

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.isRoot
import com.github.takahirom.roborazzi.captureRoboImage
import hu.runnerapp.data.AppDb
import org.robolectric.RuntimeEnvironment

class TestApp : App() {
    override fun openDb() = AppDb.inMemory(this)
    override val background get() = false
}

val testApp get() = RuntimeEnvironment.getApplication() as TestApp
val shots: String get() = System.getProperty("shots.dir")!!
