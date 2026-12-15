package com.rossradio.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.rossradio.app.ui.RossRadioApp
import com.rossradio.app.ui.radio.StationCoverEditorHost
import com.rossradio.app.ui.theme.RossRadioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge: the app draws behind the status bar and around the camera
        // punch-hole; the screens below pad their content with the system insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            RossRadioTheme {
                StationCoverEditorHost { RossRadioApp() }
            }
        }
    }
}
