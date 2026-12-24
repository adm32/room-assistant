package com.example.ava.ui.screens.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.ava.R
import com.example.ava.leds.BluetoothDeviceInfo
import com.example.ava.leds.BluetoothLedLink
import com.example.ava.leds.LedTest
import com.example.ava.leds.scanForBluetoothDevices
import com.example.ava.settings.LedSettingsStore
import com.example.ava.settings.LedStripSettings
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import timber.log.Timber
import java.io.IOException
import javax.inject.Inject

/** A test of [strip] with one of the commands to try. [isDone] once the strip showed all colours. */
data class LedTestState(
    val strip: LedStripSettings,
    val number: Int,
    val count: Int,
    val isDone: Boolean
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

    private val _testState = MutableStateFlow<LedTestState?>(null)
    val testState = _testState.asStateFlow()

    private var test: LedTest? = null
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
        startTest(ledSettingsStore.get().strips.first { it.address == device.address })
    }

    fun test(strip: LedStripSettings) = replaceJob { startTest(strip) }

    /** Tells whether the strip showed the right colours. Tries other commands if it didn't. */
    fun answerTest(strip: LedStripSettings, worked: Boolean) = replaceJob {
        val test = test ?: return@replaceJob
        when {
            worked -> {
                ledSettingsStore.update { it.withModel(strip.address, test.model) }
                _status.value = R.string.led_status_test_done
            }

            test.next() -> showTestColors(strip, test)
            else -> _status.value = R.string.led_status_test_unsupported
        }
    }

    fun remove(strip: LedStripSettings) = replaceJob {
        ledSettingsStore.update { it.minus(strip.address) }
    }

    private suspend fun startTest(strip: LedStripSettings) {
        val model = strip.model ?: return
        val test = LedTest(model) { BluetoothLedLink(context, strip.address, it) }
        this.test = test
        showTestColors(strip, test)
    }

    private suspend fun showTestColors(strip: LedStripSettings, test: LedTest) {
        _status.value = R.string.led_status_testing
        _testState.value = LedTestState(strip, test.number, test.count, isDone = false)
        try {
            if (test.showColors()) {
                _status.value = null
                _testState.value = LedTestState(strip, test.number, test.count, isDone = true)
                return
            }
            _status.value = R.string.led_status_test_unsupported
        } catch (e: IOException) {
            Timber.w(e)
            _status.value = R.string.led_status_test_failed
        }
        _testState.value = null
    }

    // Scanning makes connecting unreliable, so only do one at a time
    private fun replaceJob(block: suspend () -> Unit) {
        val previous = job
        job = viewModelScope.launch {
            previous?.cancelAndJoin()
            _testState.value = null
            _status.value = null
            block()
        }
    }
}
