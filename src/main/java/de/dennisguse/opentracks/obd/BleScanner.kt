package de.dennisguse.opentracks.obd

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.delay

/** Short BLE scan for OBD adapters (they do not pair through Android settings). */
object BleScanner {
    fun permissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    fun hasPermission(context: Context) = permissions().all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** Named devices seen in [durationMs], as (address, name); likely OBD adapters first. */
    @SuppressLint("MissingPermission")
    suspend fun scan(context: Context, durationMs: Long = 8000): List<Pair<String, String>> {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner ?: return emptyList()
        val found = linkedMapOf<String, String>()
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val name = result.scanRecord?.deviceName ?: runCatching { result.device.name }.getOrNull() ?: return
                synchronized(found) { found[result.device.address] = name }
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        runCatching { scanner.startScan(null, settings, callback) }.onFailure { return emptyList() }
        try {
            delay(durationMs)
        } finally {
            runCatching { scanner.stopScan(callback) }
        }
        return synchronized(found) { found.toList() }.sortedBy { (_, name) -> if (looksLikeObd(name)) 0 else 1 }
    }

    fun looksLikeObd(name: String): Boolean =
        listOf("OBD", "ELM", "VLINK", "V-LINK", "VEEPEAK", "VGATE", "KONNWEI", "IOS-VLINK", "ICAR").any { name.uppercase().contains(it) }
}
