package com.example.ava.updates

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext

private const val TIMEOUT_MS = 30_000

/** Opens a file on the internet, returns null if it doesn't exist. */
internal fun <T> download(url: String, read: (InputStream) -> T): T? {
    val connection = URL(url).openConnection() as HttpURLConnection
    // Always checks certificates, even if the user trusts all certificates for Home Assistant
    (connection as? HttpsURLConnection)?.sslSocketFactory =
        SSLContext.getInstance("TLS").apply { init(null, null, null) }.socketFactory
    connection.connectTimeout = TIMEOUT_MS
    connection.readTimeout = TIMEOUT_MS
    connection.useCaches = false
    try {
        return when (val code = connection.responseCode) {
            HttpURLConnection.HTTP_OK -> connection.inputStream.use(read)
            HttpURLConnection.HTTP_NOT_FOUND -> null
            else -> throw IOException("Unexpected answer: $code")
        }
    } finally {
        connection.disconnect()
    }
}

internal fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this).toHex()

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
