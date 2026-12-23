package com.example.ava.leds

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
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
 * Scans for Bluetooth devices with a name until cancelled, supported LED strips first. Includes
 * those that another app on this phone is connected to, as they can't be found by scanning.
 * Requires [LED_PERMISSIONS], fails with an IOException if scanning isn't possible.
 */
@SuppressLint("MissingPermission")
fun scanForBluetoothDevices(context: Context): Flow<List<BluetoothDeviceInfo>> = callbackFlow {
    // Null when Bluetooth is off
    val manager = context.getSystemService(BluetoothManager::class.java)
    val scanner = manager?.adapter?.bluetoothLeScanner
        ?: throw IOException("Bluetooth is turned off")
    val found = mutableMapOf<String, BluetoothDeviceInfo>()
    fun add(device: BluetoothDevice, advertisedName: String? = null) {
        val name = (advertisedName ?: device.name)?.trim()
        if (name.isNullOrEmpty() || device.address in found) return
        found[device.address] = BluetoothDeviceInfo(name, device.address)
        trySend(found.values.sortedWith(compareBy({ !it.isSupported }, { it.name }, { it.address })))
    }
    manager.getConnectedDevices(BluetoothProfile.GATT).forEach { add(it) }
    val callback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) =
            add(result.device, result.scanRecord?.deviceName)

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
