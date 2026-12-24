package com.example.ava.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.example.ava.R
import com.example.ava.permissions.LED_PERMISSIONS
import com.example.ava.permissions.hasPermissions
import com.example.ava.settings.LedSettings
import com.example.ava.settings.LedStripSettings
import com.example.ava.ui.screens.BackNavigationScreen
import com.example.ava.ui.screens.settings.components.SectionTitle
import com.example.ava.ui.screens.settings.components.SettingItem
import com.example.ava.ui.screens.settings.components.SettingsList
import com.example.ava.ui.services.rememberLaunchWithMultiplePermissions

@Composable
fun LedScreen(
    navController: NavController,
    viewModel: LedViewModel = hiltViewModel()
) = BackNavigationScreen(
    navController = navController,
    title = stringResource(R.string.label_led_strips),
) { innerPadding ->
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle(LedSettings())
    val devices by viewModel.devices.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val testState by viewModel.testState.collectAsStateWithLifecycle()
    var isPermitted by remember { mutableStateOf(context.hasPermissions(LED_PERMISSIONS)) }
    val permissionsLauncher = rememberLaunchWithMultiplePermissions(
        onPermissionGranted = { isPermitted = true }
    )

    LaunchedEffect(isPermitted) {
        if (isPermitted) viewModel.scan() else permissionsLauncher.launch(LED_PERMISSIONS)
    }

    SettingsList(innerPadding) {
        if (settings.strips.isNotEmpty()) {
            items(settings.strips, key = { it.address }) { strip ->
                SettingItem(
                    name = stringResource(R.string.label_led_strip_number, strip.number),
                    description = describe(strip.deviceName, strip.address),
                    action = {
                        Row {
                            TextButton(
                                onClick = { viewModel.test(strip) },
                                enabled = isPermitted
                            ) { Text(stringResource(R.string.label_test)) }
                            TextButton(onClick = { viewModel.remove(strip) }) {
                                Text(stringResource(R.string.label_remove))
                            }
                        }
                    }
                )
            }
            testState?.let { item { TestItem(it, viewModel::answerTest) } }
            item { Text(stringResource(R.string.description_led_strips_selected)) }
            item { HorizontalDivider() }
        }
        if (!isPermitted) {
            item {
                SettingItem(
                    modifier = Modifier.clickable { permissionsLauncher.launch(LED_PERMISSIONS) },
                    name = stringResource(R.string.label_allow_bluetooth),
                    description = stringResource(R.string.description_allow_bluetooth)
                )
            }
        } else {
            item {
                SettingItem(
                    name = stringResource(R.string.label_nearby_devices),
                    description = status?.let { stringResource(it) } ?: "",
                    action = {
                        TextButton(onClick = { viewModel.scan() }) {
                            Text(stringResource(R.string.label_scan))
                        }
                    }
                )
            }
            val (supported, unsupported) = devices
                .filter { device -> settings.strips.none { it.address == device.address } }
                .partition { it.isSupported }
            items(supported, key = { it.address }) {
                SettingItem(
                    modifier = Modifier.clickable { viewModel.add(it) },
                    name = describe(it.name, it.address),
                    description = stringResource(R.string.description_led_supported)
                )
            }
            if (unsupported.isNotEmpty()) {
                item { HorizontalDivider() }
                item { SectionTitle(stringResource(R.string.label_led_unsupported)) }
                items(unsupported, key = { it.address }) { Text(it.name) }
            }
        }
    }
}

/** Asks whether the test worked, as the strip doesn't tell. */
@Composable
private fun TestItem(state: LedTestState, onAnswer: (LedStripSettings, Boolean) -> Unit) {
    Column {
        SettingItem(
            name = stringResource(
                if (state.isDone) R.string.led_test_question else R.string.led_test_running,
                state.strip.number
            ),
            description = stringResource(R.string.led_test_progress, state.number, state.count)
        )
        Row {
            TextButton(onClick = { onAnswer(state.strip, true) }, enabled = state.isDone) {
                Text(stringResource(R.string.led_test_worked))
            }
            TextButton(onClick = { onAnswer(state.strip, false) }, enabled = state.isDone) {
                Text(stringResource(R.string.led_test_try_next))
            }
        }
    }
}

/** The end of the address tells strips with the same name apart. */
private fun describe(deviceName: String, address: String) = "$deviceName (${address.takeLast(5)})"
