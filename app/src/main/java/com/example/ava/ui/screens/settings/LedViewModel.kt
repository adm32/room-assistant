package com.example.ava.ui.screens.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ava.R
import com.example.ava.leds.BluetoothDeviceInfo
import com.example.ava.leds.BluetoothLedLink
import com.example.ava.leds.LedModel
import com.example.ava.leds.LedState
import com.example.ava.leds.scanForBluetoothDevices
import com.example.ava.settings.LedSettingsStore
import com.example.ava.settings.LedStripSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

private val TEST_STATES = listOf(
    LedState(on = true, red = 1f, green = 0f, blue = 0f),
    LedState(on = true, red = 0f, green = 1f, blue = 0f),
    LedState(on = true, red = 0f, green = 0f, blue = 1f),
    LedState(on = true)
)

@HiltViewModel
class LedViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val ledSettingsStore: LedSettingsStore
) : ViewModel() {
    val settings = ledSettingsStore.getFlow()

    private val _devices = MutableStateFlow(emptyList<BluetoothDeviceInfo>())
    val devices = _devices.asStateFlow()

    /** String resource that tells the user about the last scan or test. */
    private val _status = MutableStateFlow<Int?>(null)

    val status = _status.asStateFlow()

    private var job: Job? = null

    fun scan() = replaceJob {
        _status.value = R.string.led_status_scanning
        scanForBluetoothDevices(context)
            .catch {
                Timber.w(it)
                _status.value = R.string.led_status_scan_failed
            }
            .collect { _devices.value = it }
    }

    fun add(device: BluetoothDeviceInfo) = replaceJob {
        ledSettingsStore.update { it.plus(device.name, device.address) }
        showTestColors(ledSettingsStore.get().strips.first { it.address == device.address })
    }

    fun test(strip: LedStripSettings) = replaceJob { showTestColors(strip) }

    fun remove(strip: LedStripSettings) =
        viewModelScope.launch { ledSettingsStore.update { it.minus(strip.address) } }

    private suspend fun showTestColors(strip: LedStripSettings) {
        val model = LedModel.forName(strip.deviceName) ?: return
        val link = BluetoothLedLink(context, strip.address, model)
        _status.value = R.string.led_status_testing
        _status.value = try {
            TEST_STATES.forEach {
                link.send(model.commands(it))
                delay(1.seconds)
            }
            R.string.led_status_test_done
        } catch (e: IOException) {
            Timber.w(e)
            R.string.led_status_test_failed
        } finally {
            link.close()
        }
    }

    // Scanning makes connecting unreliable, so only do one at a time
    private fun replaceJob(block: suspend () -> Unit) {
        job?.cancel()
        job = viewModelScope.launch { block() }
    }
}
