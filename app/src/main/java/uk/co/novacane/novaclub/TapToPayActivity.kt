package uk.co.novacane.novaclub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

// Tap to Pay, in an activity of its own (opened from the pill on Home): the phone takes a card
// payment when the client taps their card on it. The screen is in NovaTapToPayScreen.kt, the
// payments in NovaTapToPay.kt.
class TapToPayActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Edge to edge with light status-bar icons, like the main app
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent {
            NovaClubTheme {
                // The sound effects only (no ambient track while taking money)
                val context = LocalContext.current
                val sound = remember { NovaSound(context) }
                DisposableEffect(Unit) { onDispose { sound.release() } }
                CosmosBackground {
                    // White text by default (the main app gets this from its Scaffold)
                    CompositionLocalProvider(LocalNovaSound provides sound, LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                        TapToPayScreen(onBack = ::finish)
                    }
                }
            }
        }
    }
}
