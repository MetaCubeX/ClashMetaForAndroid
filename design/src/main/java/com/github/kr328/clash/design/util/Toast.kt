package com.github.kr328.clash.design.util

import android.app.Activity
import android.os.Looper
import com.github.kr328.clash.design.Design
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.ui.ToastDuration
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job

suspend fun Design<*>.showExceptionToast(message: CharSequence) {
    showToast(message, ToastDuration.Long) {
        setAction(R.string.detail) { actionView ->
            val activity = this@showExceptionToast.context as? Activity
            if (activity != null && (activity.isFinishing || activity.isDestroyed)) {
                return@setAction
            }
            val dialog = MaterialAlertDialogBuilder(actionView.context)
                .setTitle(R.string.error)
                .setMessage(message)
                .setCancelable(true)
                .setPositiveButton(R.string.ok) { _, _ -> }
                .show()
            val handle = this@showExceptionToast.coroutineContext[Job]?.invokeOnCompletion {
                val dismiss: () -> Unit = { runCatching { if (dialog.isShowing) dialog.dismiss() } }
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    dismiss()
                } else {
                    root.post(dismiss)
                }
            }
            dialog.setOnDismissListener {
                handle?.dispose()
            }
        }
    }
}

suspend fun Design<*>.showExceptionToast(exception: Exception) {
    showExceptionToast(exception.message ?: "Unknown")
}