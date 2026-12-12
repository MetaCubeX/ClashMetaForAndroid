package com.github.kr328.clash.design.preference

import androidx.annotation.StringRes
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.dialog.requestModelTextInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.reflect.KMutableProperty0

fun <T> PreferenceScreen.editableText(
    value: KMutableProperty0<T>,
    adapter: NullableTextAdapter<T>,
    @StringRes title: Int,
    @StringRes placeholder: Int? = null,
    @StringRes empty: Int,
    configure: ClickablePreference.() -> Unit = {},
) {
    val preference = clickable(title).apply(configure)

    fun updateSummary(text: String?) {
        preference.summary = when (text) {
            null -> placeholder?.let { context.getText(it) }
            "" -> context.getText(empty)
            else -> text
        }
    }

    launch(Dispatchers.Main) {
        var text = withContext(Dispatchers.IO) { adapter.from(value.get()) }
        updateSummary(text)
        preference.clicked {
            this@editableText.launch(Dispatchers.Main) {
                val input = context.requestModelTextInput(
                    initial = text,
                    title = preference.title,
                    reset = context.getText(R.string.reset),
                    hint = preference.title,
                )
                val updated = withContext(Dispatchers.IO) {
                    adapter.to(input).apply(value::set)
                }
                text = adapter.from(updated)
                updateSummary(text)
            }
        }
    }
}
