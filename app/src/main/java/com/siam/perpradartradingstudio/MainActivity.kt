package com.siam.perpradartradingstudio

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.siam.perpradartradingstudio.ui.screens.TradingStudioScreen
import com.siam.perpradartradingstudio.ui.theme.PerpRadarTradingStudioTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            PerpRadarTradingStudioTheme {
                TradingStudioScreen()
            }
        }
    }
}
