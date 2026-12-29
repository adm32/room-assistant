package com.example.ava.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

private const val NO_PROBLEM = "None"
private const val APP_PACKAGE = "com.example.ava"

/**
 * Remembers why the app stopped unexpectedly, or what the phone didn't let it do, so that Home Assistant
 * can show it and nobody has to connect the phone to a computer to find out. Contains no names, addresses or anything that was said.
 */
@Singleton
class LastProblem @Inject constructor(@param:ApplicationContext private val context: Context) {
    private val file = File(context.filesDir, "last-problem.txt")
    private val _text = MutableStateFlow(NO_PROBLEM)
    val text = _text.asStateFlow()

    /** Call once when the app starts. */
    fun start() {
        runCatching {
            // An error that the app noticed itself says more than Android's reason
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) readExitReason()
            if (file.exists()) _text.value = file.readText()
        }.onFailure { Timber.w(it, "Can't read why the app stopped") }
        val default = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            record(error)
            default?.uncaughtException(thread, error)
        }
    }

    fun record(error: Throwable) {
        Timber.e(error, "Unexpected error")
        runCatching { record(describe(error)) }
    }

    fun record(problem: String) {
        val text = "${now(System.currentTimeMillis())}: $problem"
        _text.value = text
        runCatching { file.writeText(text) }.onFailure { Timber.w(it, "Can't keep: $problem") }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun readExitReason() {
        val last = context.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(null, 0, 1).firstOrNull() ?: return
        val description = last.description.orEmpty()
        val reason = when (last.reason) {
            ApplicationExitInfo.REASON_ANR -> "The app froze"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "The app crashed in ${last.libraries()}"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Android needed the memory"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Android stopped it for using too much"
            ApplicationExitInfo.REASON_SIGNALED -> "Stopped by signal ${last.status}"
            // Some phones close apps to save power, and say so in the description
            ApplicationExitInfo.REASON_USER_REQUESTED, ApplicationExitInfo.REASON_OTHER ->
                if (isUpdate(description)) return else "Stopped by the phone, $description"

            else -> return // A crash is in the file, the rest was wanted
        }
        if (last.timestamp > file.lastModified()) file.apply {
            writeText("${now(last.timestamp)}: $reason")
            setLastModified(last.timestamp)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun ApplicationExitInfo.libraries() = runCatching {
        traceInputStream?.use { librariesIn(it.readBytes().toString(Charsets.ISO_8859_1)) }
    }.getOrNull() ?: "unknown code"

    private fun now(time: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(time))
}

/** Whether Android stopped the app to put a newer version in its place. Xiaomi has its own words for that. */
internal fun isUpdate(description: String) = "installPackage" in description || "pkg removed" in description

/** The first libraries in a crash report, which are the ones that were running. */
internal fun librariesIn(report: String) =
    Regex("""lib[\w+-]+\.so""").findAll(report).map { it.value }.distinct().take(4).joinToString(", ")

/** The kind of error and where it happened. Not its message, which could contain an address. */
internal fun describe(error: Throwable): String {
    val cause = generateSequence(error) { it.cause.takeIf { cause -> cause !== it } }.take(10).last()
    val frames = cause.stackTrace.toList()
    val places = (frames.take(1) + frames.filter { it.className.startsWith(APP_PACKAGE) }.take(3)).distinct()
    return (listOf(cause.javaClass.simpleName) + places.map { "${it.fileName}:${it.lineNumber} ${it.methodName}" })
        .joinToString(", ")
}
