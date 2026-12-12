package com.github.kr328.clash.common.util

import android.util.Base64
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

class WebDavClient(
    private val baseUrl: String,
    private val username: String,
    private val password: String,
) {
    private fun basicAuthorization(): String {
        val token = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)

        return "Basic $token"
    }

    // HttpURLConnection cannot send WebDAV extension methods: setRequestMethod
    // rejects PROPFIND and no reflection hack survives OEM HttpURLConnection
    // implementations (verified on-device: the request went out as GET, which
    // jianguoyun answers with 403). Send PROPFIND over a plain socket instead.
    private fun propfind(url: URL): String {
        val port = url.port.takeIf { it != -1 } ?: url.defaultPort
        val requestPath = url.path

        val socket: Socket = if (url.protocol == "https") {
            SSLSocketFactory.getDefault().createSocket(url.host, port) as SSLSocket
        } else {
            Socket(url.host, port)
        }

        socket.soTimeout = 30_000

        socket.use { s ->
            if (s is SSLSocket) {
                s.startHandshake()

                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(url.host, s.session)) {
                    throw IOException("hostname mismatch: ${url.host}")
                }
            }

            val host = url.host + (if (port == url.defaultPort) "" else ":$port")

            val request = buildString {
                append("PROPFIND ").append(requestPath).append(" HTTP/1.1\r\n")
                append("Host: ").append(host).append("\r\n")
                append("Authorization: ").append(basicAuthorization()).append("\r\n")
                append("Depth: 1\r\n")
                append("Content-Length: 0\r\n")
                append("Connection: close\r\n")
                append("\r\n")
            }

            s.getOutputStream().apply {
                write(request.toByteArray())
                flush()
            }

            val response = s.getInputStream().readBytes().decodeToString()
            val status = response.substringBefore("\r\n")
            val code = status.split(" ").getOrNull(1)?.toIntOrNull()
                ?: throw IOException("malformed response: ${status.take(60)}")

            if (code != 207) {
                val body = response.substringAfter("\r\n\r\n", "")

                throw IOException(
                    if (body.isBlank()) "HTTP $code" else "HTTP $code: ${body.take(200)}"
                )
            }

            return response.substringAfter("\r\n\r\n", "")
        }
    }

    private fun open(path: String): HttpURLConnection {
        val url = baseUrl.trimEnd('/') + "/" + path.trimStart('/')

        val connection = URL(url).openConnection() as HttpURLConnection
        connection.requestMethod = "GET"
        connection.connectTimeout = 15_000
        connection.readTimeout = 60_000
        connection.setRequestProperty("User-Agent", "ClashMetaForAndroid")
        connection.setRequestProperty("Authorization", basicAuthorization())

        return connection
    }

    fun listBackupFiles(path: String = ""): List<String> {
        val dir = path.trim('/')
        val url = URL(baseUrl.trimEnd('/') + (if (dir.isEmpty()) "/" else "/$dir/"))
        val xml = propfind(url)

        val basePath = url.path.trimEnd('/')
        val prefix = if (dir.isEmpty()) "" else "$dir/"

        val hrefRegex = Regex("<(?:[A-Za-z]+:)?href[^>]*>([^<]+)</(?:[A-Za-z]+:)?href>")

        return hrefRegex.findAll(xml)
            .mapNotNull { match ->
                val href = URLDecoder.decode(match.groupValues[1], "UTF-8")

                if (href.trimEnd('/') == basePath)
                    return@mapNotNull null // the directory itself

                val name = href.trimEnd('/').removePrefix(basePath).trim('/')

                name.takeIf { it.isNotEmpty() }?.let { prefix + it }
            }
            .filter { it.contains("-backup-") && it.endsWith(".zip") }
            .distinct()
            .sorted()
            .toList()
    }

    fun download(path: String): ByteArray {
        val connection = open(path)

        return try {
            val code = connection.responseCode

            if (code !in 200..299) {
                throw IOException("HTTP $code")
            }

            connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }
}
