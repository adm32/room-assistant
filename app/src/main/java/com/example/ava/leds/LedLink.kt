package com.example.ava.leds

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import com.example.ava.permissions.LED_PERMISSIONS
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val CONNECT_TIMEOUT = 15.seconds
private val WRITE_TIMEOUT = 3.seconds

// The controllers drop commands that arrive too quickly after each other
internal val COMMAND_PAUSE = 150.milliseconds
private val HANDSHAKE_PAUSE = 1.seconds

/** The controller doesn't have the characteristic that the model's commands are written to. */
class UnsupportedModelException(model: LedModel) :
    IOException("LED strip doesn't accept ${model.id} commands")

/** Sends commands to an LED controller. */
interface LedLink {
    val isConnected: Boolean

    /**
     * Sends the commands in order with a [pause] after each, connecting first if needed. Throws an
     * IOException on failure.
     */
    suspend fun send(commands: List<ByteArray>, pause: Duration = COMMAND_PAUSE)

    /** Makes the connection as quick as possible, for many commands in a row. */
    fun hurry(isHurrying: Boolean) {}

    fun close()
}

/** Bluetooth Low Energy connection to an LED controller. Requires [LED_PERMISSIONS]. */
@SuppressLint("MissingPermission")
class BluetoothLedLink(
    private val context: Context,
    private val address: String,
    private val model: LedModel
) : LedLink {
    private class Connection(val gatt: BluetoothGatt, val callback: Callback) {
        lateinit var characteristic: BluetoothGattCharacteristic
    }

    private class Callback : BluetoothGattCallback() {
        /** Whether each step (connect, then every write) succeeded, closed when disconnected. */
        val results = Channel<Boolean>(Channel.UNLIMITED)

        @Volatile
        var isConnected = true

        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                if (!gatt.discoverServices()) results.trySend(false)
            } else {
                isConnected = false
                results.close(IOException("LED strip disconnected, status $status"))
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            results.trySend(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int
        ) {
            results.trySend(status == BluetoothGatt.GATT_SUCCESS)
        }

        suspend fun awaitSuccess(timeout: Duration, step: String) {
            val succeeded = withTimeoutOrNull(timeout) { results.receive() }
                ?: throw IOException("LED strip timed out: $step")
            if (!succeeded) throw IOException("LED strip failed: $step")
        }
    }

    private var connection: Connection? = null

    override val isConnected get() = connection?.callback?.isConnected == true

    override suspend fun send(commands: List<ByteArray>, pause: Duration) {
        val connection = connection?.takeIf { it.callback.isConnected } ?: connect()
        commands.forEach { connection.write(it, pause) }
    }

    override fun hurry(isHurrying: Boolean) {
        connection?.gatt?.requestConnectionPriority(
            if (isHurrying) BluetoothGatt.CONNECTION_PRIORITY_HIGH
            else BluetoothGatt.CONNECTION_PRIORITY_BALANCED
        )
    }

    override fun close() {
        connection?.gatt?.run {
            disconnect()
            close()
        }
        connection = null
    }

    private suspend fun connect(): Connection {
        close()
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter?.isEnabled != true) throw IOException("Bluetooth is turned off")
        val callback = Callback()
        val gatt = adapter.getRemoteDevice(address)
            .connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Bluetooth is not available")
        // Store it before waiting, so that close() releases it if this fails or is cancelled
        return Connection(gatt, callback).also {
            connection = it
            callback.awaitSuccess(CONNECT_TIMEOUT, "connect")
            it.characteristic = gatt.services
                .firstNotNullOfOrNull { service -> service.getCharacteristic(model.characteristicUuid) }
                ?: throw UnsupportedModelException(model)
            model.handshake().forEach { command -> it.write(command, HANDSHAKE_PAUSE) }
        }
    }

    private suspend fun Connection.write(command: ByteArray, pause: Duration) {
        // Some controllers ignore the kind of write they don't announce
        val type = if (characteristic.properties and
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0
        ) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(characteristic, command, type) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            characteristic.run {
                writeType = type
                value = command
                gatt.writeCharacteristic(this)
            }
        }
        if (!started) throw IOException("LED strip failed: write not started")
        callback.awaitSuccess(WRITE_TIMEOUT, "write")
        delay(pause)
    }
}
