package com.example.ava.ui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.example.ava.R
import com.example.ava.settings.VoiceSatelliteSettingsStore
import com.example.ava.updates.Updates
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class UpdateQuestionViewModel @Inject constructor(
    private val satelliteSettingsStore: VoiceSatelliteSettingsStore,
    private val updates: Updates
) : ViewModel() {
    val isOpen = satelliteSettingsStore.getFlow().map {
        it.autoUpdate && !it.askedForUpdates && !updates.app.isAllowed
    }

    fun answer(allow: Boolean) = viewModelScope.launch {
        satelliteSettingsStore.askedForUpdates.set(true)
        if (allow) updates.app.openPermission()
    }
}

/** Asks once to let the app update itself, so that nobody has to look for it in the settings. */
@Composable
fun UpdateQuestion(viewModel: UpdateQuestionViewModel = hiltViewModel()) {
    val isOpen by viewModel.isOpen.collectAsStateWithLifecycle(false)
    if (!isOpen) return
    AlertDialog(
        onDismissRequest = { viewModel.answer(allow = false) },
        title = { Text(stringResource(R.string.question_updates)) },
        text = { Text(stringResource(R.string.description_question_updates)) },
        confirmButton = {
            TextButton(onClick = { viewModel.answer(allow = true) }) {
                Text(stringResource(R.string.label_allow))
            }
        },
        dismissButton = {
            TextButton(onClick = { viewModel.answer(allow = false) }) {
                Text(stringResource(R.string.label_not_now))
            }
        }
    )
}
