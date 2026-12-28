package com.example.ava.updates

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.profileinstaller.ProfileVerifier
import com.example.ava.BuildConfig
import com.example.ava.notifications.showUpdateNotification
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import timber.log.Timber
import java.io.File
import java.io.InputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

private const val EXTRA_BY_USER = "com.example.ava.BY_USER"

/** The kind of profile that a release has is for Android 12 and newer. */
private const val PROFILES_SINCE = Build.VERSION_CODES.S
private const val VERIFIES_WITHIN = 30L
private val json = Json { ignoreUnknownKeys = true }

/** The newest version of the app. Every release has this as update.json. */
@Serializable
data class AppRelease(
    val versionCode: Int,
    val versionName: String,
    val file: String,
    val size: Long,
    val sha256: String,
    /** Tells Android what to translate into machine code while it installs the app, which makes it much smoother. */
    val profile: AppProfile? = null
)

@Serializable
data class AppProfile(val file: String, val size: Long, val sha256: String)

enum class UpdateStatus { IDLE, CHECKING, INSTALLING, FAILED }

data class AppUpdateState(
    /** Null if there is nothing newer. */
    val release: AppRelease? = null,
    val status: UpdateStatus = UpdateStatus.IDLE,
    val isChecked: Boolean = false
)

/**
 * Installs new versions of the app from its GitHub releases. Android only accepts them if they are
 * signed with the same key as this version.
 */
@Singleton
class AppUpdater @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val _state = MutableStateFlow(AppUpdateState())
    val state = _state.asStateFlow()
    private val mutex = Mutex()

    /** The version that Android wants the user to confirm, which a notification asks for. */
    @Volatile
    private var waitsForUser: AppRelease? = null

    /** Whether the user lets the app install updates. */
    val isAllowed get() = context.packageManager.canRequestPackageInstalls()

    suspend fun check() = exclusively(UpdateStatus.CHECKING) {
        val newest = download("${BuildConfig.RELEASE_URL}/update.json") { it.readBytes() }
            ?.let { json.decodeFromString(AppRelease.serializer(), it.decodeToString()) }
        _state.update { it.copy(release = newest?.takeIf { it.versionCode > BuildConfig.VERSION_CODE }, isChecked = true) }
        own = newest?.takeIf { it.versionCode == BuildConfig.VERSION_CODE }
    }

    /** What is known about the version that runs, if it is the newest one. */
    @Volatile
    private var own: AppRelease? = null
    private val triedFile = File(context.filesDir, "translated-version.txt")

    /**
     * Whether Android runs this version without having translated it, for example because a browser installed it.
     * Then it would only get smooth after a night with the screen off.
     */
    fun isSlow(): Boolean {
        if (Build.VERSION.SDK_INT < PROFILES_SINCE || own?.profile == null) return false
        if (runCatching { triedFile.readText() }.getOrNull() == BuildConfig.VERSION_CODE.toString()) return false
        val status = runCatching { ProfileVerifier.getCompilationStatusAsync().get(VERIFIES_WITHIN, TimeUnit.SECONDS) }
            .onFailure { Timber.w(it, "Can't see how the app runs") }.getOrNull() ?: return false
        Timber.i("How the app runs: ${status.profileInstallResultCode}, translated: ${status.isCompiledWithProfile}")
        return !status.isCompiledWithProfile
    }

    /** Installs the version that runs once more, this time with its profile. The app restarts for that. */
    suspend fun speedUp() {
        val release = own ?: return
        if (!isAllowed) return
        // only once, whatever happens
        triedFile.writeText(BuildConfig.VERSION_CODE.toString())
        exclusively(UpdateStatus.INSTALLING) { install(release, byUser = false, from = File(context.applicationInfo.sourceDir)) }
    }

    /**
     * Downloads and installs the new version, which restarts the app.
     * @param byUser Whether Android may ask the user to confirm it. It normally doesn't need to.
     */
    suspend fun install(byUser: Boolean) {
        val release = _state.value.release ?: return
        if (!byUser && release == waitsForUser) return
        if (!isAllowed) {
            Timber.w("Not allowed to install updates")
            if (byUser) openPermission()
            return
        }
        exclusively(UpdateStatus.INSTALLING) { install(release, byUser) }
    }

    fun openPermission() = context.startActivity(
        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    )

    /** [from] is where the app already is on this phone, null if it has to be downloaded. */
    private fun install(release: AppRelease, byUser: Boolean, from: File? = null) {
        require(release.file.matches(Regex("[A-Za-z0-9._-]+\\.apk"))) { "Unexpected file: ${release.file}" }
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(release.size)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        installer.openSession(installer.createSession(params)).use { session ->
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                val take = { input: InputStream ->
                    session.openWrite("base.apk", 0, release.size).use { output ->
                        input.copyTo(DigestOutputStream(output, digest))
                        session.fsync(output)
                    }
                }
                (if (from != null) from.inputStream().use(take) else download("${BuildConfig.RELEASE_URL}/${release.file}", take))
                    ?: error("The new version is missing")
                check(digest.digest().toHex() == release.sha256) { "The new version is damaged" }
                // it also works without, only slower
                runCatching { release.profile?.let { session.add(it) } }.onFailure {
                    Timber.w(it, "Can't get the profile of the app")
                    if (from != null) throw it
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val result = Intent(context, UpdateReceiver::class.java).putExtra(EXTRA_BY_USER, byUser)
                session.commit(PendingIntent.getBroadcast(context, 0, result, flags).intentSender)
            } catch (e: Exception) {
                session.abandon()
                throw e
            }
        }
    }

    /** Android expects it to be called like the app. */
    private fun PackageInstaller.Session.add(profile: AppProfile) {
        if (Build.VERSION.SDK_INT < PROFILES_SINCE) return
        require(profile.file.matches(Regex("[A-Za-z0-9._-]+\\.dm"))) { "Unexpected file: ${profile.file}" }
        val data = download("${BuildConfig.RELEASE_URL}/${profile.file}") { it.readBytes() } ?: error("It is missing")
        check(data.sha256() == profile.sha256) { "It is damaged" }
        openWrite("base.dm", 0, data.size.toLong()).use {
            it.write(data)
            fsync(it)
        }
    }

    internal fun onInstallResult(intent: Intent) {
        // After a success the app is replaced, which ends this one
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Timber.i("Updated")
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                Timber.i("Android wants the user to confirm the update")
                _state.update { it.copy(status = UpdateStatus.IDLE) }
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    if (intent.getBooleanExtra(EXTRA_BY_USER, false)) {
                        context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    } else {
                        waitsForUser = _state.value.release
                        showUpdateNotification(context, it)
                    }
                }
            }

            else -> {
                Timber.w("Couldn't update the app ($status): $message")
                _state.update { it.copy(status = UpdateStatus.FAILED) }
            }
        }
    }

    private suspend fun exclusively(status: UpdateStatus, action: suspend () -> Unit) {
        if (!mutex.tryLock()) return
        try {
            _state.update { it.copy(status = status) }
            withContext(Dispatchers.IO) { action() }
            // Installing goes on until its result arrives
            if (status == UpdateStatus.CHECKING) _state.update { it.copy(status = UpdateStatus.IDLE) }
        } catch (e: Exception) {
            _state.update { it.copy(status = UpdateStatus.FAILED) }
            if (e is kotlinx.coroutines.CancellationException) throw e
            Timber.w(e, "Couldn't update the app")
        } finally {
            mutex.unlock()
        }
    }
}

@AndroidEntryPoint
class UpdateReceiver : BroadcastReceiver() {
    @Inject
    lateinit var appUpdater: AppUpdater

    override fun onReceive(context: Context, intent: Intent) = appUpdater.onInstallResult(intent)
}
