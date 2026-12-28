package com.example.ava.ui.screens.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.ava.R
import com.example.ava.hub.HubActivity
import com.example.ava.hub.homeAppQuestion
import com.example.ava.hub.isHomeApp
import com.example.ava.hub.openHomeAppChoice
import com.example.ava.ui.screens.settings.components.SettingItem
import com.example.ava.ui.screens.settings.components.SwitchSetting

/** Opens the home screen, and makes it the one that the home button opens. */
@Composable
fun HubSettingItems() {
    val context = LocalContext.current
    var isHome by remember { mutableStateOf(context.isHomeApp()) }
    LifecycleResumeEffect(Unit) {
        isHome = context.isHomeApp()
        onPauseOrDispose { }
    }
    val question = rememberLauncherForActivityResult(StartActivityForResult()) {
        isHome = context.isHomeApp()
        // some phones answer no without asking
        if (isHome) context.startActivity(Intent(context, HubActivity::class.java)) else context.openHomeAppChoice()
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingItem(
            modifier = Modifier.clickable { context.startActivity(Intent(context, HubActivity::class.java)) },
            name = stringResource(R.string.label_hub),
            description = stringResource(R.string.description_hub)
        )
        SwitchSetting(
            name = stringResource(R.string.label_hub_home),
            description = stringResource(R.string.description_hub_home),
            value = isHome,
            onCheckedChange = {
                val ask = if (isHome) null else context.homeAppQuestion()
                if (ask != null) question.launch(ask) else context.openHomeAppChoice()
            }
        )
    }
}
