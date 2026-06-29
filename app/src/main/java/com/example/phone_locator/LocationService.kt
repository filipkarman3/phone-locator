package com.example.phone_locator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * A Foreground Service that runs persistently in the background.
 * It periodically captures the device's GPS/Network location and sends it to a remote server.
 */
class LocationService : Service() {

    companion object {
        private val _connectionStatus = MutableStateFlow<ConnectionStatus>(ConnectionStatus.CONNECTION_NOT_FOUND)
        // Publicly expose the connection status as a read-only StateFlow
        val connectionStatus = _connectionStatus.asStateFlow()
    }

    // SupervisorJob ensures that if one coroutine fails, the others (and the scope) keep running.
    private val job = SupervisorJob()
    // Coroutine scope for background tasks (IO-optimized for network/disk operations).
    private val scope = CoroutineScope(Dispatchers.IO + job)
    // Reference to the background loop to prevent creating multiple timers.
    private var loopJob: kotlinx.coroutines.Job? = null
    
    private lateinit var locationManager: LocationManager
    private var lastLocation: Location? = null
    private var targetIp: String? = null
    private var targetPort: Int? = null
    private var sendIntervalSeconds: Long = 10L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Initialize the system service that provides access to location hardware.
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        // Android requires a foreground service to display a notification to the user.
        startForegroundService()
    }

    /**
     * Triggered every time context.startService() or startForegroundService() is called.
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val sharedPref = getSharedPreferences("locator_prefs", Context.MODE_PRIVATE)
        
        // Extract the IP and Port from the intent, or fall back to saved preferences
        val destination = intent?.getStringExtra("DESTINATION") ?: sharedPref.getString("saved_ip", null)
        val interval = intent?.getLongExtra("INTERVAL", -1L).let { 
            if (it == null || it == -1L) sharedPref.getString("saved_interval", "10")?.toLongOrNull() ?: 10L
            else it
        }
        
        var configChanged = false

        if (destination != null && destination.contains(":")) {
            val parts = destination.split(":")
            val newIp = parts[0]
            val newPort = parts[1].toIntOrNull()
            
            if (newIp != targetIp || newPort != targetPort) {
                targetIp = newIp
                targetPort = newPort
                configChanged = true
            }
        }
        
        if (interval != sendIntervalSeconds) {
            sendIntervalSeconds = interval
            // Update notification to reflect new interval
            updateNotification()
            configChanged = true
        }

        // If the IP, Port or Interval changed, we restart the loop to get immediate feedback
        if (configChanged) {
            _connectionStatus.value = ConnectionStatus.CONNECTING // Show "Connecting..." in UI
            loopJob?.cancel()
            loopJob = null
        }

        // Try to get the last known location immediately so we don't start with null
        println("fetching initial location")
        fetchInitialLocation()

        // Initialize the heartbeat loop.
        if (loopJob == null) {
            loopJob = scope.launch {
                while (true) {
                    sendLocation()
                    delay(sendIntervalSeconds.seconds)
                }
            }
        }

        try {
            // Request updates from GPS hardware matching our send interval
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER,
                sendIntervalSeconds * 1000L,
                0f,
                locationListener
            )
            // Request updates from Network fallback matching our send interval
            locationManager.requestLocationUpdates(
                LocationManager.NETWORK_PROVIDER,
                sendIntervalSeconds * 1000L,
                0f,
                locationListener
            )
        } catch (e: SecurityException) {
            // This occurs if the user has not granted location permissions.
        }

        // START_STICKY tells Android to restart this service if the system kills it for memory.
        return START_STICKY
    }

    /**
     * Tries to grab the most recent location known by any provider (GPS or Network).
     */
    private fun fetchInitialLocation() {
        try {
            val providers = locationManager.getProviders(true)
            for (provider in providers) {
                println("checking provider...")
                val loc = locationManager.getLastKnownLocation(provider)
                if (loc != null) {
                    println("provider has a location")
                    // Use the most recent location found across all providers
                    if (lastLocation == null || loc.time > lastLocation!!.time) {
                        lastLocation = loc
                    }
                } else {
                    println("no location")
                }
            }
        } catch (e: SecurityException) {
            // Permission not granted yet
            println(e.toString())
        }
    }

    /**
     * Listener that updates our local variable whenever the hardware finds a new location.
     */
    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            lastLocation = location
        }
    }

    /**
     * Attempts to open a raw TCP socket to the destination and write the coordinates.
     */
    private fun sendLocation() {
        println("Debug: lastLocation=$lastLocation, targetIp=$targetIp, targetPort=$targetPort")
        if (lastLocation==null) {
            _connectionStatus.value = ConnectionStatus.LOCATION_NOT_FOUND
            return
        } else if (targetIp==null || targetPort==null) {
            _connectionStatus.value = ConnectionStatus.CONNECTION_NOT_FOUND
            return
        }
        val loc = lastLocation ?: return
        val ip = targetIp ?: return
        val port = targetPort ?: return

        try {
            val socket = Socket()
            // Connect with a 5-second timeout to prevent the service from hanging.
            socket.connect(InetSocketAddress(ip, port), 5000)
            val output: OutputStream = socket.getOutputStream()
            val message = "${loc.latitude},${loc.longitude}\n"
            output.write(message.toByteArray())
            output.flush()
            socket.close()
            _connectionStatus.value = ConnectionStatus.CONNECTED
        } catch (e: Exception) {
            println(e.toString())
            _connectionStatus.value = ConnectionStatus.CONNECTION_NOT_FOUND
            // If the server is offline or network is down, we fail silently and try again in 10s.
        }
    }

    /**
     * Sets up the Notification Channel (required for Android 8.0+) and starts the foreground state.
     */
    private fun startForegroundService() {
        val channelId = "location_service_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Location Sharing",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(channel)
        }

        startForeground(1, createNotification())
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(1, createNotification())
    }

    private fun createNotification(): Notification {
        val channelId = "location_service_channel"
        
        // Intent to open MainActivity when notification is clicked
        val intent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Phone Locator Active")
            .setContentText("Sending location every $sendIntervalSeconds seconds")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent) // Make it clickable
            .build()
    }

    override fun onDestroy() {
        super.onDestroy()
        // Stop all background coroutines and the location listener to save battery when service stops.
        job.cancel()
        try {
            locationManager.removeUpdates(locationListener)
        } catch (e: Exception) {
            // Ignore errors during cleanup.
        }
    }
}
