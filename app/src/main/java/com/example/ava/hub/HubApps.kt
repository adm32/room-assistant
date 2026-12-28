package com.example.ava.hub

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import com.example.ava.hub.ui.HubApp
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.launch
import timber.log.Timber
import java.text.Collator
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

/** As many apps as fit on the home screen of a phone. */
private const val APPS_TO_BEGIN_WITH = 13

/** The apps on this device. */
@Singleton
class HubApps @Inject constructor(@ApplicationContext private val context: Context) {
    private val launcher = context.getSystemService(LauncherApps::class.java)
    private val me = Process.myUserHandle()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val isStarted = AtomicBoolean()
    private val changes = MutableSharedFlow<Unit>(1, 0, BufferOverflow.DROP_OLDEST)
    private val _all = MutableStateFlow<List<HubApp>>(emptyList())

    /** All apps by their names. */
    val all = _all.asStateFlow()

    @OptIn(FlowPreview::class)
    fun start() {
        if (isStarted.getAndSet(true)) return
        val callback = object : LauncherApps.Callback() {
            override fun onPackageAdded(name: String?, user: UserHandle?) = changed()
            override fun onPackageChanged(name: String?, user: UserHandle?) = changed()
            override fun onPackageRemoved(name: String?, user: UserHandle?) = changed()
            override fun onPackagesAvailable(names: Array<out String>?, user: UserHandle?, replacing: Boolean) = changed()
            override fun onPackagesUnavailable(names: Array<out String>?, user: UserHandle?, replacing: Boolean) = changed()
        }
        launcher.registerCallback(callback, Handler(Looper.getMainLooper()))
        changed()
        scope.launch {
            // an update of an app is told in many pieces
            changes.debounce { if (_all.value.isEmpty()) 0.milliseconds else 1500.milliseconds }.collect { load() }
        }
    }

    private fun changed() {
        changes.tryEmit(Unit)
    }

    private fun load() {
        val order = Collator.getInstance()
        val known = _all.value.associateBy { it.key }
        runCatching {
            _all.value = launcher.getActivityList(null, me).mapNotNull { app ->
                runCatching {
                    val key = app.componentName.flattenToShortString()
                    // the version isn't known here, so an app's new icon shows after a restart
                    known[key] ?: app.getIcon(0).let {
                        val icon = it.toAppIcon()
                        HubApp(key, app.label.toString(), icon, it.toAppSign(icon))
                    }
                }.onFailure { Timber.w(it, "Can't read an app") }.getOrNull()
            }.sortedWith { a, b -> order.compare(a.label, b.label) }
        }.onFailure { Timber.w(it, "Can't read the apps") }
    }

    fun launch(app: HubApp) = attempt {
        val component = ComponentName.unflattenFromString(app.key) ?: return@attempt
        context.startActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        )
    }

    fun about(app: HubApp) = attempt {
        val component = ComponentName.unflattenFromString(app.key) ?: return@attempt
        launcher.startAppDetailsActivity(component, me, null, null)
    }

    private fun attempt(what: () -> Unit) {
        runCatching(what).onFailure { Timber.w(it, "Can't open the app") }
    }
}

/**
 * The keys of the apps for the home screen: the [chosen] ones, or else the ones with these [names].
 * An app may be called "Google Chrome" instead of "Chrome". Without any the first ones are taken.
 */
internal fun appsForHome(
    installed: List<Pair<String, String>>, chosen: List<String>?, names: List<String>
): List<String> {
    if (chosen != null) {
        val known = installed.map { it.first }.toSet()
        return chosen.filter { it in known }
    }
    val found = names.mapNotNull { name ->
        (installed.find { it.second.equals(name, ignoreCase = true) }
            ?: installed.find { " ${it.second} ".contains(" $name ", ignoreCase = true) })?.first
    }.distinct()
    return found.ifEmpty { installed.take(APPS_TO_BEGIN_WITH).map { it.first } }
}
