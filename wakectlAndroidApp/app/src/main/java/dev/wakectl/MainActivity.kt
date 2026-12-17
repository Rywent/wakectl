package dev.wakectl

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dagger.hilt.android.AndroidEntryPoint
import dev.wakectl.presentation.navigation.AppNavigation
import dev.wakectl.ui.theme.WakectlTheme

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val systemBar = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(
            statusBarStyle = systemBar,
            navigationBarStyle = systemBar
        )

        setContent {
            WakectlTheme {
                AppNavigation()
            }
        }
    }
}
