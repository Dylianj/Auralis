package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AuralisApp
import com.example.ui.AuralisViewModel
import com.example.ui.theme.AuralisTheme

class MainActivity : ComponentActivity() {

    private lateinit var viewModel: AuralisViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        val appContainer = (application as AuralisApplication).container
        viewModel = ViewModelProvider(
            this,
            AuralisViewModel.Factory(appContainer),
        )[AuralisViewModel::class.java]

        setContent {
            val prefs by viewModel.preferences.collectAsStateWithLifecycle()
            AuralisTheme(darkTheme = prefs.darkThemeEnabled) {
                AuralisApp(viewModel = viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (::viewModel.isInitialized) {
            viewModel.refreshAudioPermissionAndScan()
        }
    }
}
