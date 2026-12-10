package dev.lily.app.towniso

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

class IsoTownActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(Color(0xFF11151E))) {
                IsoTownScreen(onExit = { finish() })
            }
        }
    }
}
