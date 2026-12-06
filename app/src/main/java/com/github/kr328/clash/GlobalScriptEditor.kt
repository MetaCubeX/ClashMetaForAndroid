package com.github.kr328.clash

import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ListView
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.util.withProfile
import com.github.kr328.clash.service.util.importedDir
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import com.github.kr328.clash.core.bridge.Bridge
import com.github.kr328.clash.design.R
import com.github.kr328.clash.service.store.ScriptEntry
import com.github.kr328.clash.service.store.GlobalScript
import java.util.UUID
import com.github.kr328.clash.service.util.sendOverrideChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import javax.net.ssl.HttpsURLConnection

private const val maxBytes = 1024 * 1024

private fun ProvidersActivity.rawUrl(address: String): URL {
    val invalid = getString(R.string.script_invalid_url)
    val uri = try { URI(address) } catch (_: Exception) { throw IllegalArgumentException(invalid) }
    require(uri.scheme.equals("https", true) && uri.userInfo == null && uri.port in listOf(-1, 443)) { invalid }
    val parts = uri.rawPath.orEmpty().removePrefix("/").split("/")
    require(parts.none { it.isEmpty() || it == "." || it == ".." }) { invalid }
    val path = when {
        uri.host.equals("github.com", true) && parts.size >= 5 && parts[2] in listOf("blob", "raw") ->
            parts.take(2) + parts.drop(3)
        uri.host.equals("raw.githubusercontent.com", true) && parts.size >= 4 -> parts
        else -> throw IllegalArgumentException(invalid)
    }
    return URL("https://raw.githubusercontent.com/" + path.joinToString("/"))
}

private fun ProvidersActivity.downloadScript(address: String): String {
    val connection = rawUrl(address).openConnection() as HttpsURLConnection
    try {
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.instanceFollowRedirects = false
        val status = connection.responseCode
        require(status == 200) { "GitHub HTTP $status" }
        val bytes = ByteArrayOutputStream()
        connection.inputStream.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                require(bytes.size() + n <= maxBytes) { getString(R.string.script_invalid_file) }
                bytes.write(buffer, 0, n)
            }
        }
        return Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes.toByteArray()))
            .toString().removePrefix("\uFEFF")
    } finally {
        connection.disconnect()
    }
}

private suspend fun ProvidersActivity.validate(source: String, withActiveProfile: Boolean) {
    require(source.isNotBlank()) { getString(R.string.script_empty) }
    require('\u0000' !in source && source.toByteArray().size <= maxBytes) { getString(R.string.script_invalid_file) }
    val profile = if (withActiveProfile) withProfile { queryActive() } else null
    Clash.setAgeSecretKey(profile?.ageSecretKey)
    val path = profile?.let { importedDir.resolve(it.uuid.toString()).absolutePath }
    Bridge.nativeValidateScript(source, path, profile?.name)?.let { throw IllegalArgumentException(it) }
}

internal suspend fun ProvidersActivity.editGlobalScripts() {
    try {
        val saved = withContext(Dispatchers.IO) { GlobalScript.read(this@editGlobalScripts) }
        ScriptLibraryDialog(this, saved).show()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        MaterialAlertDialogBuilder(this).setMessage(e.localizedMessage)
            .setPositiveButton(R.string.script_new) { _, _ -> ScriptLibraryDialog(this, GlobalScript()).show() }
            .setNegativeButton(R.string.cancel, null).show()
    }
}

private class ScriptLibraryDialog(private val activity: ProvidersActivity, private var library: GlobalScript) {
    private val view = activity.layoutInflater.inflate(R.layout.dialog_script_library, null)
    private val enabled = view.findViewById<SwitchCompat>(R.id.script_enabled)
    private val list = view.findViewById<ListView>(R.id.script_list)
    private val dialog = MaterialAlertDialogBuilder(activity)
        .setTitle(R.string.global_extension_script)
        .setView(view)
        .setNeutralButton(R.string.script_new, null)
        .setPositiveButton(R.string.close, null)
        .create()

    private var busy = false
    private var selectionJob: Job? = null
    private val adapter = object : BaseAdapter() {
        override fun getCount() = library.entries.size
        override fun getItem(position: Int) = library.entries[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView ?: activity.layoutInflater.inflate(R.layout.item_script_entry, parent, false)
            val entry = getItem(position)
            row.findViewById<RadioButton>(R.id.script_choice).apply {
                text = entry.name
                isChecked = entry.id == library.selectedId
                isEnabled = !busy
                setOnClickListener { select(library.copy(selectedId = entry.id)) }
            }
            row.findViewById<ImageButton>(R.id.script_edit).apply {
                contentDescription = activity.getString(R.string.script_edit_named, entry.name)
                isEnabled = !busy
                setOnClickListener { edit(entry) }
            }
            return row
        }
    }

    fun show() {
        list.adapter = adapter
        list.emptyView = view.findViewById(R.id.script_empty_message)
        enabled.setOnClickListener { select(library.copy(enabled = enabled.isChecked)) }
        dialog.setOnDismissListener { selectionJob?.cancel() }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { edit(null) }
        refresh()
    }

    private fun refresh() {
        enabled.isChecked = library.enabled
        enabled.isEnabled = !busy && library.entries.isNotEmpty()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isEnabled = !busy
        adapter.notifyDataSetChanged()
    }

    private suspend fun commit(next: GlobalScript) {
        val apply = library.activeScript != next.activeScript
        if (next.enabled && (apply || next.selectedId != library.selectedId || !library.enabled)) {
            withContext(Dispatchers.IO) { activity.validate(next.selected!!.source, true) }
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            withContext(Dispatchers.IO) {
                next.save(activity)
                if (apply) activity.sendOverrideChanged()
            }
            library = next
            refresh()
        }
    }

    private fun select(next: GlobalScript) {
        if (busy) return
        busy = true
        refresh()
        selectionJob = activity.launch {
            try {
                commit(next)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(activity).setMessage(e.localizedMessage)
                    .setPositiveButton(R.string.close, null).show()
            } finally {
                busy = false
                refresh()
            }
        }
    }

    private fun edit(entry: ScriptEntry?) {
        val form = activity.layoutInflater.inflate(R.layout.dialog_global_script, null)
        val name = form.findViewById<EditText>(R.id.script_name)
        val url = form.findViewById<EditText>(R.id.script_url)
        val source = form.findViewById<EditText>(R.id.script_source)
        val scroll = form.findViewById<ScrollView>(R.id.script_scroll)
        val fetch = form.findViewById<Button>(R.id.script_fetch)
        val status = form.findViewById<TextView>(R.id.script_status)
        name.setText(entry?.name)
        url.setText(entry?.url)
        source.setText(entry?.source)
        var fetchedFrom = entry?.url.orEmpty()
        var job: Job? = null

        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(if (entry == null) R.string.script_new else R.string.global_extension_script)
            .setView(form)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.save, null)
        if (entry != null) builder.setNeutralButton(R.string.delete, null)
        val editor = builder.create()
        editor.setOnDismissListener { job?.cancel() }
        editor.show()
        editor.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val save = editor.getButton(AlertDialog.BUTTON_POSITIVE)
        val delete = editor.getButton(AlertDialog.BUTTON_NEUTRAL)
        val controls = listOf(name, url, source, fetch, save, delete)

        fun runEdit(block: suspend () -> Unit) {
            if (job?.isActive == true) return
            job = activity.launch {
                controls.forEach { it.isEnabled = false }
                status.text = ""
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    status.text = e.localizedMessage ?: e.toString()
                } finally {
                    controls.forEach { it.isEnabled = true }
                }
            }
        }

        suspend fun download(address: String): String {
            status.setText(R.string.script_fetching)
            return withContext(Dispatchers.IO) { activity.downloadScript(address) }
        }

        fetch.setOnClickListener {
            runEdit {
                val address = url.text.toString().trim()
                val downloaded = download(address)
                withContext(Dispatchers.IO) { activity.validate(downloaded, false) }
                source.setText(downloaded)
                scroll.scrollTo(0, 0)
                if (name.text.isBlank()) name.setText(address.substringBefore('?').substringAfterLast('/'))
                fetchedFrom = address
                status.setText(R.string.script_fetched)
            }
        }
        save.setOnClickListener {
            runEdit {
                val address = url.text.toString().trim()
                val label = name.text.toString().trim().ifEmpty { address.substringBefore('?').substringAfterLast('/') }
                require(label.isNotBlank()) { activity.getString(R.string.script_name) }
                require(library.entries.none { it.id != entry?.id && it.name.equals(label, true) }) {
                    activity.getString(R.string.script_duplicate_name)
                }
                val text = if (address.isNotEmpty() && address != fetchedFrom) download(address) else source.text.toString()
                val item = ScriptEntry(entry?.id ?: UUID.randomUUID().toString(), label, address, text)
                val entries = if (entry == null) library.entries + item else library.entries.map {
                    if (it.id == item.id) item else it
                }
                val next = library.copy(entries = entries, selectedId = library.selectedId ?: item.id)
                if (next.activeScript == library.activeScript || !next.enabled || next.selectedId != item.id) {
                    withContext(Dispatchers.IO) { activity.validate(text, false) }
                }
                commit(next)
                editor.dismiss()
            }
        }
        if (entry != null) delete.setOnClickListener {
            MaterialAlertDialogBuilder(activity)
                .setMessage(activity.getString(R.string.script_delete_confirm, entry.name))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
                    runEdit {
                        val remaining = library.entries.filterNot { it.id == entry.id }
                        val next = if (entry.id == library.selectedId)
                            GlobalScript(false, remaining.firstOrNull()?.id, remaining)
                        else library.copy(entries = remaining)
                        commit(next)
                        editor.dismiss()
                    }
                }.show()
        }
    }
}
