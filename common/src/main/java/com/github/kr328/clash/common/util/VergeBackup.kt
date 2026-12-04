package com.github.kr328.clash.common.util

import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.util.zip.ZipInputStream

data class VergeProfile(
    val name: String,
    val url: String,
)

object VergeBackup {
    // Directory Verge creates under the configured WebDAV URL to store backups
    // (clash-verge-rev/src-tauri/src/utils/dirs.rs BACKUP_DIR)
    const val BACKUP_DIR = "clash-verge-rev-backup"

    fun parseRemoteProfiles(zip: ByteArray): List<VergeProfile> {
        ZipInputStream(ByteArrayInputStream(zip)).use { stream ->
            while (true) {
                val entry = stream.nextEntry ?: break

                if (entry.name == "profiles.yaml") {
                    return parseProfilesYaml(stream.readBytes().decodeToString())
                }
            }
        }

        throw FileNotFoundException("profiles.yaml not found in backup")
    }

    internal fun parseProfilesYaml(text: String): List<VergeProfile> {
        val profiles = mutableListOf<VergeProfile>()

        var inItems = false
        var type: String? = null
        var name: String? = null
        var url: String? = null

        fun unquote(value: String): String {
            return value.trim()
                .removeSurrounding("\"")
                .removeSurrounding("'")
        }

        fun flush() {
            val n = name
            val u = url

            if (type == "remote" && !n.isNullOrEmpty() && !u.isNullOrEmpty()) {
                profiles.add(VergeProfile(n, u))
            }

            type = null
            name = null
            url = null
        }

        for (line in text.lines()) {
            val trimmed = line.trim()

            when {
                !inItems && line.trimEnd() == "items:" -> inItems = true

                inItems && trimmed.startsWith("- ") -> {
                    flush()

                    val kv = trimmed.removePrefix("- ")
                    when {
                        kv.startsWith("type:") -> type = unquote(kv.removePrefix("type:"))
                        kv.startsWith("name:") -> name = unquote(kv.removePrefix("name:")).takeIf { it != "null" }
                        kv.startsWith("url:") -> url = unquote(kv.removePrefix("url:"))
                    }
                }

                inItems && line.startsWith(" ") -> when {
                    trimmed.startsWith("type:") -> type = unquote(trimmed.removePrefix("type:"))
                    trimmed.startsWith("name:") -> name = unquote(trimmed.removePrefix("name:")).takeIf { it != "null" }
                    trimmed.startsWith("url:") -> url = unquote(trimmed.removePrefix("url:"))
                }

                inItems -> {
                    flush()
                    inItems = false
                }
            }
        }

        flush()

        return profiles
    }
}
