package com.example.ava.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ava.BuildConfig
import com.example.ava.R
import com.example.ava.ui.screens.settings.components.SettingItem
import com.example.ava.ui.screens.settings.components.SwitchSetting
import com.example.ava.updates.UpdateStatus
import com.example.ava.updates.Updates

/** Keeps the app up to date without installing an APK by hand. */
@Composable
fun UpdateSettings(updates: Updates, autoUpdate: Boolean, enabled: Boolean, onAutoUpdateChange: (Boolean) -> Unit) {
    val state by updates.app.state.collectAsStateWithLifecycle()
    var isAllowed by remember { mutableStateOf(updates.app.isAllowed) }
    // The user returns from the system settings
    LifecycleResumeEffect(Unit) {
        isAllowed = updates.app.isAllowed
        onPauseOrDispose { }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SwitchSetting(
            name = stringResource(R.string.label_auto_update),
            description = stringResource(R.string.description_auto_update),
            value = autoUpdate,
            enabled = enabled,
            onCheckedChange = onAutoUpdateChange
        )
        SettingItem(
            modifier = Modifier.clickable { updates.app.openPermission() },
            name = stringResource(R.string.label_allow_updates),
            description = stringResource(R.string.description_allow_updates),
            value = allowedText(isAllowed)
        )
        val release = state.release
        SettingItem(
            modifier = Modifier.clickable {
                if (release != null) updates.installNow() else updates.checkNow()
            },
            name = stringResource(R.string.label_app_version, BuildConfig.VERSION_NAME),
            description = when (state.status) {
                UpdateStatus.CHECKING -> stringResource(R.string.update_checking)
                UpdateStatus.INSTALLING -> stringResource(R.string.update_installing)
                UpdateStatus.FAILED -> stringResource(R.string.update_failed)
                UpdateStatus.IDLE -> when {
                    release != null -> stringResource(R.string.update_available, release.versionName)
                    state.isChecked -> stringResource(R.string.update_none)
                    else -> stringResource(R.string.update_check)
                }
            }
        )
    }
}
