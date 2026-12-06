package com.github.kr328.clash.service.store

import android.content.Context
import android.system.Os
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class ScriptEntry(val id: String, val name: String, val url: String, val source: String)

data class GlobalScript(
    val enabled: Boolean = false,
    val selectedId: String? = null,
    val entries: List<ScriptEntry> = emptyList(),
) {
    val selected get() = entries.firstOrNull { it.id == selectedId }
    val activeScript get() = if (enabled) selected?.source.orEmpty() else ""

    fun save(context: Context) {
        val target = file(context)
        val tmp = File.createTempFile("extension-", ".tmp", target.parentFile)
        try {
            tmp.outputStream().use {
                val scripts = JSONArray()
                entries.forEach { entry ->
                    scripts.put(JSONObject().put("id", entry.id).put("name", entry.name)
                        .put("url", entry.url).put("source", entry.source))
                }
                val data = JSONObject().put("enabled", enabled).put("selected", selectedId)
                    .put("scripts", scripts)
                it.write(data.toString().toByteArray(Charsets.UTF_8))
                it.fd.sync()
            }
            // The UI and VPN service may read the same file from different processes.
            Os.rename(tmp.path, target.path)
        } finally {
            tmp.delete()
        }
    }

    companion object {
        private fun file(context: Context) = context.filesDir.resolve("global-extension.json")

        fun read(context: Context): GlobalScript {
            val file = file(context)
            if (!file.exists()) return GlobalScript()
            val data = JSONObject(file.readText())
            val enabled = data.getBoolean("enabled")
            if (!data.has("scripts")) {
                val url = data.getString("url")
                val source = data.getString("source")
                if (url.isBlank() && source.isBlank()) return GlobalScript()
                val name = url.substringBefore('?').substringAfterLast('/').ifBlank { "script.js" }
                val legacy = ScriptEntry("legacy", name, url, source)
                return GlobalScript(enabled, legacy.id, listOf(legacy))
            }
            val scripts = data.getJSONArray("scripts")
            val entries = List(scripts.length()) { index ->
                val obj = scripts.getJSONObject(index)
                ScriptEntry(obj.getString("id"), obj.getString("name"), obj.getString("url"), obj.getString("source"))
            }
            return GlobalScript(enabled, data.optString("selected").takeIf { it.isNotEmpty() }, entries)
        }
    }
}
