package com.github.kr328.clash.common.util

import android.util.Base64
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

class WebDavClient(
    private val baseUrl: String,
    private val username: String,
    private val password: String,
) {
    private fun basicAuthorization(): String {
        val token = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)

        return "Basic $token"
    }

    private fun open(method: String, path: String): HttpURLConnection {
        val url = baseUrl.trimEnd('/') + "/" + path.trimStart('/')

        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = method
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("Authorization", basicAuthorization())

        return connection
    }

    private fun HttpURLConnection.responseBody(): ByteArray {
        val code = responseCode

        if (code !in 200..299) {
            throw IOException("HTTP $code")
        }

        val stream = if (code in 200..299) inputStream else errorStream

        return stream.use { it.readBytes() }
    }

    fun listBackupFiles(): List<String> {
        val connection = open("PROPFIND", "")

        connection.setRequestProperty("Depth", "1")

        val xml = try {
            String(connection.responseBody())
        } finally {
            connection.disconnect()
        }

        val hrefRegex = Regex("<(?:[A-Za-z]+:)?href[^>]*>([^<]+)</(?:[A-Za-z]+:)?href>")

        return hrefRegex.findAll(xml)
            .mapNotNull { match ->
                URLDecoder.decode(match.groupValues[1], "UTF-8")
                    .substringAfterLast('/')
                    .takeIf { it.isNotEmpty() }
            }
            .filter { it.contains("-backup-") && it.endsWith(".zip") }
            .distinct()
            .sorted()
            .toList()
    }

    fun download(path: String): ByteArray {
        val connection = open("GET", path)

        return try {
            connection.responseBody()
        } finally {
            connection.disconnect()
        }
    }
}
