package com.example.ava.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.ava.R
import com.example.ava.permissions.SystemSetting
import com.example.ava.settings.VoiceSatelliteSettingsStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SetupQuestionViewModel @Inject constructor(
    private val satelliteSettingsStore: VoiceSatelliteSettingsStore
) : ViewModel() {
    /** Empty if the user doesn't want to be asked. */
    val settings = satelliteSettingsStore.getFlow().map { settings ->
        when {
            settings.askedForSetup -> emptyList()
            settings.autoUpdate -> SystemSetting.entries
            else -> SystemSetting.entries - SystemSetting.UPDATES
        }
    }

    fun dontAskAgain() = viewModelScope.launch { satelliteSettingsStore.askedForSetup.set(true) }
}

/**
 * Leads through the system settings that are still missing, so that nobody has to look for them.
 * Isn't shown if there are none.
 */
@Composable
fun SetupQuestion(viewModel: SetupQuestionViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val settings by viewModel.settings.collectAsStateWithLifecycle(emptyList())
    var allowed by remember { mutableStateOf(SystemSetting.entries.filter { it.isAllowed(context) }) }
    // The user returns from the system settings
    LifecycleResumeEffect(Unit) {
        allowed = SystemSetting.entries.filter { it.isAllowed(context) }
        onPauseOrDispose { }
    }
    val missing = settings - allowed.toSet()
    val next = missing.firstOrNull() ?: return
    AlertDialog(
        onDismissRequest = { },
        title = { Text(pluralStringResource(R.plurals.setup_title, missing.size, missing.size)) },
        text = { Text(stringResource(next.description)) },
        confirmButton = {
            TextButton(onClick = { next.open(context) }) { Text(stringResource(R.string.label_open)) }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.dontAskAgain() }) { Text(stringResource(R.string.label_not_now)) }
        }
    )
}
