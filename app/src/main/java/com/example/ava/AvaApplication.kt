package com.example.ava

import android.app.Application
import com.example.ava.diagnostics.LastProblem
import dagger.hilt.android.HiltAndroidApp
import timber.log.Timber
import javax.inject.Inject

@HiltAndroidApp
class AvaApplication : Application() {
    @Inject
    lateinit var lastProblem: LastProblem

    override fun onCreate() {
        super.onCreate()
        Timber.plant(Timber.DebugTree())
        lastProblem.start()
    }
}