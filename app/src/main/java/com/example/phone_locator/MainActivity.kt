package com.example.phone_locator

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.phone_locator.ui.theme.PhonelocatorTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            PhonelocatorTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    IPInputScreen(modifier = Modifier.padding(innerPadding))
                }
            }
        }
    }
}

/**
 * The main screen of the application containing a single input field for the destination server.
 * It handles permission requests and starts the background location service.
 */
@Composable
fun IPInputScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val sharedPref = remember { context.getSharedPreferences("locator_prefs", android.content.Context.MODE_PRIVATE) }
    
    // State to hold the current text in the IP:PORT input box, initialized from saved preferences
    var ipText by remember { mutableStateOf(sharedPref.getString("saved_ip", "") ?: "") }
    
    // State to hold the send interval in seconds
    var intervalText by remember { mutableStateOf(sharedPref.getString("saved_interval", "10") ?: "10") }
    
    // Collect the connection status from the LocationService
    val connectionStatus by LocationService.connectionStatus.collectAsState()

    // Register a launcher for permission requests. This is 'remembered' across 
    // UI refreshes (recompositions).
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> /* We assume permissions are granted for this simple implementation */ }

    // LaunchedEffect(Unit) runs exactly once when this screen first appears.
    // It is used here to trigger the initial permission requests.
    LaunchedEffect(Unit) {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).apply {
            // Android 13+ requires explicit permission to show notifications
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    // LaunchedEffect(ipText, intervalText) triggers whenever user input changes.
    // This allows us to react to user input and start/update the service automatically.
    LaunchedEffect(ipText, intervalText) {
        // Save the current input to persistence
        sharedPref.edit()
            .putString("saved_ip", ipText)
            .putString("saved_interval", intervalText)
            .apply()

        // Simple check to see if the input follows the "IP:PORT" format
        if (ipText.contains(":") && ipText.split(":").size == 2) {
            val intent = Intent(context, LocationService::class.java).apply {
                putExtra("DESTINATION", ipText)
                putExtra("INTERVAL", intervalText.toLongOrNull() ?: 10L)
            }
            // Start the service in the foreground to prevent the system from killing it
            // this runs every time we type anything in, but calling a startForegroundService whilst one is alr running is p cheap
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center
    ) {
        TextField(
            value = ipText,
            onValueChange = { ipText = it },
            label = { Text("IP:PORT") }
        )
        
        Spacer(modifier = Modifier.height(8.dp))

        TextField(
            value = intervalText,
            onValueChange = { if (it.all { char -> char.isDigit() }) intervalText = it },
            label = { Text("Location ping interval (seconds)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = when (connectionStatus) {
                ConnectionStatus.CONNECTED -> "IP and port found"
                ConnectionStatus.CONNECTION_NOT_FOUND -> "IP and port not found"
                ConnectionStatus.CONNECTING -> "Connecting..."
                ConnectionStatus.LOCATION_NOT_FOUND -> "Cannot get phone location"
            },
            color = when (connectionStatus) {
                ConnectionStatus.CONNECTED -> Color.Green
                ConnectionStatus.CONNECTION_NOT_FOUND -> Color.Red
                else -> Color.Yellow
            }
        )
    }
}
