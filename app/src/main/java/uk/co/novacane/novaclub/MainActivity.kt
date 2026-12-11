package uk.co.novacane.novaclub

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

// The first thing Android opens when the app starts
class MainActivity : ComponentActivity() {
    // Runs once when the app opens
    override fun onCreate(savedInstanceState: Bundle?) {
        // Do Android's normal start-up work first
        super.onCreate(savedInstanceState)
        // Use the full screen, edge to edge, with light status-bar icons even when the phone is in light mode (the app is always space-dark)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        // Set up the notification channels (flash sales), so notifications have somewhere to go
        createNotificationChannels(this)
        // Put our UI on screen
        setContent {
            // Wrap everything in the Nova colours
            NovaClubTheme {
                // Draw the app
                NovaClubApp()
            }
        }
    }
}
