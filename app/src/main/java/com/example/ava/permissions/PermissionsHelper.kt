package com.example.ava.permissions

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

val VOICE_SATELLITE_PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS)
} else {
    arrayOf(Manifest.permission.RECORD_AUDIO)
}

/** Needed to find and control Bluetooth LED strips. */
val LED_PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
    arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
} else {
    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
}

fun Context.hasPermissions(permissions: Array<String>) =
    permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
