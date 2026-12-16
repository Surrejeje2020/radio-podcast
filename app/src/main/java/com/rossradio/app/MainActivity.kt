package com.rossradio.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rossradio.app.ui.RossRadioApp
import com.rossradio.app.ui.radio.StationCoverEditorHost
import com.rossradio.app.ui.theme.RossRadioTheme

class MainActivity : ComponentActivity() {

    /** Action of an app icon shortcut waiting to be handled. */
    private val shortcut = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge: the app draws behind the status bar and around the camera
        // punch-hole; the screens below pad their content with the system insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) takeShortcut(intent)
        val settings = (application as RossRadioApplication).settings
        setContent {
            val systemColors by settings.systemColors.collectAsStateWithLifecycle()
            RossRadioTheme(dynamic = systemColors) {
                StationCoverEditorHost {
                    RossRadioApp(
                        shortcut = shortcut.value,
                        onShortcutHandled = { shortcut.value = null },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeShortcut(intent)
    }

    private fun takeShortcut(intent: Intent?) {
        val action = intent?.action
        if (action == ACTION_PLAY_LAST_STATION || action == ACTION_CONTINUE_EPISODE || action == ACTION_PLAY_NEWS || action == ACTION_OPEN_ALARM || action == ACTION_OPEN_STATS) shortcut.value = action
    }

    companion object {
        const val ACTION_PLAY_LAST_STATION = "com.rossradio.app.PLAY_LAST_STATION"
        const val ACTION_CONTINUE_EPISODE = "com.rossradio.app.CONTINUE_EPISODE"
        const val ACTION_PLAY_NEWS = "com.rossradio.app.PLAY_NEWS"
        const val ACTION_OPEN_ALARM = "com.rossradio.app.OPEN_ALARM"
        const val ACTION_OPEN_STATS = "com.rossradio.app.OPEN_STATS"
    }
}
