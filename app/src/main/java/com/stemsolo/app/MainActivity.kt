package com.stemsolo.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.viewmodel.compose.viewModel
import com.stemsolo.app.ui.StemSoloScreen
import com.stemsolo.app.ui.StemSoloViewModel
import com.stemsolo.app.ui.theme.StemSoloTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            StemSoloTheme {
                val vm: StemSoloViewModel = viewModel()
                StemSoloScreen(viewModel = vm)
            }
        }
    }
}
