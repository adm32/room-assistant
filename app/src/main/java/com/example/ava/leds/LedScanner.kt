package com.example.ava.leds

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import com.example.ava.permissions.LED_PERMISSIONS
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import timber.log.Timber
import java.io.IOException

data class BluetoothDeviceInfo(val name: String, val address: String) {
    val isSupported = LedModel.forName(name) != null
}

/**
 * Scans for Bluetooth devices with a name until cancelled, supported LED strips first.
 * Requires [LED_PERMISSIONS], fails with an IOException if scanning isn't possible.
 */
@SuppressLint("MissingPermission")
fun scanForBluetoothDevices(context: Context): Flow<List<BluetoothDeviceInfo>> = callbackFlow {
    // Null when Bluetooth is off
    val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
        ?: throw IOException("Bluetooth is turned off")
    val found = mutableSetOf<BluetoothDeviceInfo>()
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val name = result.scanRecord?.deviceName?.trim()
            if (!name.isNullOrEmpty() && found.add(BluetoothDeviceInfo(name, result.device.address)))
                trySend(found.sortedWith(compareBy({ !it.isSupported }, { it.name })))
        }

        override fun onScanFailed(errorCode: Int) {
            close(IOException("Bluetooth scan failed, error $errorCode"))
        }
    }
    val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
    scanner.startScan(null, settings, callback)
    awaitClose {
        // Throws if Bluetooth was turned off in the meantime
        runCatching { scanner.stopScan(callback) }.onFailure { Timber.w(it) }
    }
}
