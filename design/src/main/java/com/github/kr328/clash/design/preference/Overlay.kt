package com.github.kr328.clash.design.preference

import android.app.Activity
import android.content.Context
import androidx.recyclerview.widget.RecyclerView
import com.github.kr328.clash.design.databinding.DialogPreferenceListBinding
import com.github.kr328.clash.design.dialog.FullScreenDialog
import com.github.kr328.clash.design.util.applyLinearAdapter
import com.github.kr328.clash.design.util.layoutInflater
import com.github.kr328.clash.design.util.root
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal enum class EditableListOverlayResult {
    Cancel, Apply, Reset
}

private var overlayOpen = false

internal suspend fun requestEditableListOverlay(
    context: Context,
    adapter: RecyclerView.Adapter<*>,
    title: CharSequence,
    addNewItem: suspend () -> Unit
): EditableListOverlayResult {
    if (overlayOpen) return EditableListOverlayResult.Cancel
    if (context is Activity && (context.isFinishing || context.isDestroyed)) {
        return EditableListOverlayResult.Cancel
    }

    overlayOpen = true
    try {
        return coroutineScope {
            val childScope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))
            var addItemJob: Job? = null
            try {
                suspendCancellableCoroutine { ctx ->
                    val dialog = FullScreenDialog(context)
                    val binding = DialogPreferenceListBinding
                        .inflate(context.layoutInflater, context.root, false)

                    binding.surface = dialog.surface
                    binding.mainList.applyLinearAdapter(context, adapter)
                    binding.titleView.text = title

                    binding.newView.setOnClickListener {
                        if (addItemJob?.isActive == true) return@setOnClickListener
                        addItemJob = childScope.launch {
                            addNewItem()
                        }
                    }

                    binding.resetView.setOnClickListener {
                        if (ctx.isActive) {
                            ctx.resume(EditableListOverlayResult.Reset)
                        }

                        dialog.dismiss()
                    }

                    binding.cancelView.setOnClickListener {
                        dialog.dismiss()
                    }

                    binding.okView.setOnClickListener {
                        if (ctx.isActive) {
                            ctx.resume(EditableListOverlayResult.Apply)
                        }

                        dialog.dismiss()
                    }

                    dialog.setContentView(binding.root)

                    dialog.setOnDismissListener {
                        addItemJob?.cancel()
                        if (ctx.isActive) {
                            ctx.resume(EditableListOverlayResult.Cancel)
                        }
                    }

                    ctx.invokeOnCancellation {
                        addItemJob?.cancel()
                        dialog.dismiss()
                    }

                    dialog.show()
                }
            } finally {
                childScope.cancel()
            }
        }
    } finally {
        overlayOpen = false
    }
}