package com.example.ava

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.example.ava.permissions.VOICE_SATELLITE_PERMISSIONS
import com.example.ava.services.EXTRA_START_SATELLITE
import com.example.ava.ui.MainNavHost
import com.example.ava.ui.UpdateQuestion
import com.example.ava.ui.services.ServiceViewModel
import com.example.ava.ui.services.rememberLaunchWithMultiplePermissions
import com.example.ava.ui.theme.AvaTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val serviceViewModel: ServiceViewModel by viewModels()
    private val isRestart get() = intent.getBooleanExtra(EXTRA_START_SATELLITE, false)

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (isRestart && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            // The app has to be visible to start the satellite, even if the device is locked
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        setContent {
            AvaTheme {
                OnCreate()
                MainNavHost()
                UpdateQuestion()
            }
        }
    }

    @Composable
    fun OnCreate() {
        val permissionsLauncher = rememberLaunchWithMultiplePermissions(
            onPermissionGranted = { serviceViewModel.autoStartServiceIfRequired(force = isRestart) }
        )
        DisposableEffect(Unit) {
            permissionsLauncher.launch(VOICE_SATELLITE_PERMISSIONS)
            onDispose { }
        }
    }
}