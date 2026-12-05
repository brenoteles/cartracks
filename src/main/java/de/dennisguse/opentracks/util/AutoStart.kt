package de.dennisguse.opentracks.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import de.dennisguse.opentracks.services.QuickControls
import de.dennisguse.opentracks.services.TrackRecordingServiceConnection

/**
 * Starting a trip without the phone screen: from the Android Auto screen or when the car's
 * Bluetooth connects. Android only grants location to a service started this way when the app
 * may use location "all the time"; otherwise the service drops the trip and [start] reports false.
 */
object AutoStart {
    private const val TAG = "AutoStart"
    private const val PREFS = "CarTracksPrefs"
    private const val KEY_ANDROID_AUTO = "aa_auto_start"
    private const val KEY_BLUETOOTH = "bt_auto_start_direct"

    /** Start a trip when CarTracks opens on the Android Auto screen. */
    fun onAndroidAuto(context: Context) = prefs(context).getBoolean(KEY_ANDROID_AUTO, true)
    fun setOnAndroidAuto(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_ANDROID_AUTO, on).apply()

    /** Start a trip (instead of offering a notification) when the car's Bluetooth connects. */
    fun onBluetooth(context: Context) = prefs(context).getBoolean(KEY_BLUETOOTH, true)
    fun setOnBluetooth(context: Context, on: Boolean) = prefs(context).edit().putBoolean(KEY_BLUETOOTH, on).apply()

    fun hasLocation(context: Context) =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    /** "Permitir o tempo todo": needed to record when the trip starts with the phone screen off. */
    fun hasBackgroundLocation(context: Context) = hasLocation(context) &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            context.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)

    /** Starts recording; [onResult] gets true when a trip is (already) recording, on the main thread. */
    fun start(context: Context, onResult: (Boolean) -> Unit) {
        val app = context.applicationContext
        if (QuickControls.isRecording(app)) {
            onResult(true)
            return
        }
        if (!hasLocation(app)) {
            onResult(false)
            return
        }
        try {
            TrackRecordingServiceConnection.executeStarted(app) { service, _ ->
                val ok = service.isRecording || service.startNewTrack() != null
                Log.i(TAG, "Trip start without the phone screen: $ok")
                onResult(ok)
            }
        } catch (e: RuntimeException) {
            // IllegalStateException: background service start not allowed right now
            Log.w(TAG, "Could not start the recording service", e)
            onResult(false)
        }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
