- Replaced the default Greeting UI in MainActivity.kt with an IP:PORT input text box centered on the screen.
### Added background location tracking and network transmission
Implemented a Foreground Service (`LocationService.kt`) that retrieves the device's coordinates using `LocationManager` (no Google Services dependency) every 10 seconds and sends them to the specified IP:PORT via a TCP socket. Updated `MainActivity.kt` to handle runtime permissions for location and notifications, and to start the service when a valid IP:PORT format is detected.
- Added necessary permissions (`INTERNET`, `ACCESS_FINE_LOCATION`, `FOREGROUND_SERVICE`, etc.) to `AndroidManifest.xml`.
- implemented `LocationService` with a 10-second coroutine loop and socket connection.
- added permission requesting logic and service triggering in `MainActivity.kt`.
### Code Documentation and Bug Fixes
- Added detailed comments to `IPInputScreen` in `MainActivity.kt` explaining `Context`, `LaunchedEffect`, and `rememberLauncherForActivityResult`.
- Fixed a bug in `LocationService.kt` where multiple location-sending loops were being created every time the user updated the IP address; now only a single persistent loop is maintained.
### Added live connection status feedback
Implemented a status monitoring system using `StateFlow` to provide real-time feedback on whether the app successfully connected to the target server.
- modified `LocationService.kt`: Added a `companion object` with a `connectionStatus` StateFlow. Updated `sendLocation()` to set this status to `true` on successful socket connection and `false` on failure.
- modified `MainActivity.kt`: Updated `IPInputScreen` to observe the `connectionStatus` flow and display a colored message ("IP and port found" in green, "IP and port not found" in red, or "Connecting..." in yellow when null) below the input field.
### Added debug logging to LocationService
Added a `println` statement at the beginning of `sendLocation()` in `LocationService.kt` to help diagnose why the connection status might be stuck on "Connecting...". This log displays the current state of location data and the target server address in the terminal/Logcat.
- modified `app/src/main/java/com/example/phone_locator/LocationService.kt:sendLocation` (line 120): added debug message to track null values
### Improved Location Initialization
Implemented `fetchInitialLocation()` in `LocationService.kt` to seed `lastLocation` with the system's `getLastKnownLocation` immediately upon service start. This ensures the app can start sending coordinates without waiting for a fresh GPS/Network fix, which can be slow if the device is stationary or indoors.
- modified `LocationService.kt`: Added `fetchInitialLocation()` and integrated it into `onStartCommand`.
### Improved Connection Feedback Responsiveness
Modified `LocationService` to immediately restart the location-sending loop whenever the target IP, port, or send interval is changed. This ensures that the connection status in the UI updates instantly rather than waiting for the previous timer to expire, which is especially important for long intervals.
- modified `LocationService.kt:onStartCommand`: Added change detection for IP, Port, and Interval. Cancels and restarts `loopJob` on change to trigger an immediate `sendLocation()` call.
### Boot Notification
Updated `BootReceiver.kt` to display a notification upon system boot instead of automatically starting the background service or the main app UI. The notification remains in the tray and, when clicked, launches the app, allowing the user to decide when to start location tracking.
- modified `BootReceiver.kt`: implemented `onReceive` to create a notification channel and post a clickable notification that opens `MainActivity`.
### Clickable Notifications
Updated the `LocationService` notification to be clickable. When the user taps the notification, it now launches the `MainActivity`, satisfying the requirement for the app to be runnable from its background state.
- modified `LocationService.kt`: Added a `PendingIntent` to the notification in `createNotification()`.
- modified `LocationService.kt`: Updated `onStartCommand` to automatically load settings from `SharedPreferences` if the starting `Intent` is null or missing extras, ensuring robust autonomous operation.
### Battery Optimization
Updated `LocationService.kt` to synchronize the hardware location request interval with the user-defined transmission interval. This prevents the GPS hardware from polling every 5 seconds when the data is only being sent at much longer intervals (e.g., every 60 seconds), significantly reducing battery consumption.
- modified `LocationService.kt:onStartCommand`: hardware `requestLocationUpdates` now uses `sendIntervalSeconds`.
- Refactored the UI from a `Box` to a `Column` to support multiple vertical elements.
### Persistence of IP and Port
Implemented data persistence using `SharedPreferences` to ensure that the user's entered IP and port are saved and automatically restored when the app is reopened.
- modified `MainActivity.kt`: Initialized `ipText` state from `SharedPreferences` and added logic to save the input string whenever it changes.
