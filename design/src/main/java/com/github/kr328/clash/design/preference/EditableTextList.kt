package com.github.kr328.clash.design.preference

import android.content.Context
import androidx.annotation.StringRes
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.adapter.EditableTextListAdapter
import com.github.kr328.clash.design.adapter.EditableTextMapAdapter
import com.github.kr328.clash.design.databinding.DialogEditableMapTextFieldBinding
import com.github.kr328.clash.design.dialog.requestModelTextInput
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.reflect.KMutableProperty0

private fun <T> PreferenceScreen.editableCollection(
    value: KMutableProperty0<T?>,
    @StringRes title: Int,
    configure: ClickablePreference.() -> Unit,
    size: (T) -> Int,
    edit: suspend (T?, CharSequence) -> T?,
) {
    val preference = clickable(title).apply(configure)

    fun updateSummary(current: T?) {
        preference.summary = when (val count = current?.let(size)) {
            null -> context.getText(R.string.dont_modify)
            0 -> context.getString(R.string.empty)
            else -> context.getString(R.string.format_elements, count)
        }
    }

    launch(Dispatchers.Main) {
        var current = withContext(Dispatchers.IO) { value.get() }
        updateSummary(current)
        preference.clicked {
            this@editableCollection.launch(Dispatchers.Main) {
                val updated = edit(current, preference.title)
                withContext(Dispatchers.IO) { value.set(updated) }
                current = updated
                updateSummary(updated)
            }
        }
    }
}

fun PreferenceScreen.editableTextList(
    value: KMutableProperty0<List<String>?>,
    @StringRes title: Int,
    configure: ClickablePreference.() -> Unit = {},
) = editableCollection(value, title, configure, { it.size }) { initialValue, label ->
    val recyclerAdapter = EditableTextListAdapter(context, initialValue.orEmpty().toMutableList())
    val result = requestEditableListOverlay(context, recyclerAdapter, label) {
        val text = context.requestModelTextInput(initial = "", title = label, hint = label)
        if (text.isNotBlank()) recyclerAdapter.addElement(text)
    }

    when (result) {
        EditableListOverlayResult.Cancel -> initialValue
        EditableListOverlayResult.Apply -> recyclerAdapter.values
        EditableListOverlayResult.Reset -> null
    }
}

fun PreferenceScreen.editableTextMap(
    value: KMutableProperty0<Map<String, String>?>,
    @StringRes title: Int,
    configure: ClickablePreference.() -> Unit = {},
) = editableCollection(value, title, configure, { it.size }) { initialValue, label ->
    val entries = withContext(Dispatchers.Default) {
        initialValue.orEmpty().toList().toMutableList()
    }
    val recyclerAdapter = EditableTextMapAdapter(context, entries)
    val result = requestEditableListOverlay(context, recyclerAdapter, label) {
        requestModelInputEntry(context, label)?.let(recyclerAdapter::addElement)
    }

    when (result) {
        EditableListOverlayResult.Cancel -> initialValue
        EditableListOverlayResult.Apply -> recyclerAdapter.values.toMap()
        EditableListOverlayResult.Reset -> null
    }
}

private suspend fun requestModelInputEntry(
    context: Context,
    title: CharSequence
): Pair<String, String>? {
    return suspendCancellableCoroutine { ctx ->
        val binding = DialogEditableMapTextFieldBinding
            .inflate(context.layoutInflater, context.root, false)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(title)
            .setNegativeButton(R.string.cancel) { _, _ -> }
            .setPositiveButton(R.string.ok) { _, _ ->
                val k = binding.keyView.text?.toString()?.trim() ?: ""
                val v = binding.valueView.text?.toString()?.trim() ?: ""

                if (k.isNotEmpty() && v.isNotEmpty()) {
                    ctx.resume(k to v)
                }
            }
            .setView(binding.root)
            .create()

        dialog.setOnCancelListener {
            if (!ctx.isCompleted) {
                ctx.resume(null)
            }
        }

        dialog.show()
    }
}