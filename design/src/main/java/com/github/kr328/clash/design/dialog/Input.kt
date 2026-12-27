package com.github.kr328.clash.design.dialog

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AlertDialog
import androidx.core.widget.doOnTextChanged
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.databinding.DialogTextFieldBinding
import com.github.kr328.clash.design.util.*
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

private sealed class TextInputResult {
    object Cancelled : TextInputResult()
    object Reset : TextInputResult()
    data class Confirmed(val value: String) : TextInputResult()
}

suspend fun Context.requestModelTextInput(
    initial: String,
    title: CharSequence,
    hint: CharSequence? = null,
    error: CharSequence? = null,
    validator: Validator = ValidatorAcceptAll,
): String {
    return this.requestModelTextInput(initial, title, null, hint, error, validator)!!
}

suspend fun Context.requestModelTextInputOrNull(
    initial: String,
    title: CharSequence,
    hint: CharSequence? = null,
    error: CharSequence? = null,
    validator: Validator = ValidatorAcceptAll,
): String? {
    return when (val result = requestModelTextInputInternal(initial, title, null, hint, error, validator)) {
        is TextInputResult.Confirmed -> result.value
        TextInputResult.Cancelled, TextInputResult.Reset -> null
    }
}

suspend fun Context.requestModelTextInput(
    initial: String?,
    title: CharSequence,
    reset: CharSequence?,
    hint: CharSequence? = null,
    error: CharSequence? = null,
    validator: Validator = ValidatorAcceptAll,
): String? {
    return when (val result = requestModelTextInputInternal(initial, title, reset, hint, error, validator)) {
        is TextInputResult.Confirmed -> result.value
        TextInputResult.Reset -> null
        TextInputResult.Cancelled -> initial
    }
}

private suspend fun Context.requestModelTextInputInternal(
    initial: String?,
    title: CharSequence,
    reset: CharSequence?,
    hint: CharSequence? = null,
    error: CharSequence? = null,
    validator: Validator = ValidatorAcceptAll,
): TextInputResult {
    if (this is Activity && (isFinishing || isDestroyed)) {
        return TextInputResult.Cancelled
    }

    return suspendCancellableCoroutine {
        val binding = DialogTextFieldBinding
            .inflate(layoutInflater, this.root, false)

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(binding.root)
            .setCancelable(true)
            .setPositiveButton(R.string.ok) { _, _ ->
                if (!it.isActive) return@setPositiveButton
                val text = binding.textField.text?.toString() ?: ""

                if (validator(text))
                    it.resume(TextInputResult.Confirmed(text))
                else
                    it.resume(TextInputResult.Cancelled)
            }
            .setNegativeButton(R.string.cancel) { _, _ -> }
            .setOnDismissListener { _ ->
                if (it.isActive)
                    it.resume(TextInputResult.Cancelled)
            }

        if (reset != null) {
            builder.setNeutralButton(reset) { _, _ ->
                if (it.isActive)
                    it.resume(TextInputResult.Reset)
            }
        }

        val dialog = builder.create()

        it.invokeOnCancellation {
            dialog.dismiss()
        }

        dialog.setOnShowListener {
            if (hint != null)
                binding.textLayout.hint = hint

            binding.textField.apply {
                binding.textLayout.isErrorEnabled = error != null

                doOnTextChanged { text, _, _, _ ->
                    if (!validator(text?.toString() ?: "")) {
                        if (error != null)
                            binding.textLayout.error = error

                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = false
                    } else {
                        if (error != null)
                            binding.textLayout.error = null

                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled = true
                    }
                }

                setText(initial)

                setSelection(0, initial?.length ?: 0)

                requestTextInput()
            }
        }

        dialog.show()
    }
}