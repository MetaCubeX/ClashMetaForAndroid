package com.github.kr328.clash.design.preference

import android.app.Activity
import android.os.Looper
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.ListPopupWindow
import com.github.kr328.clash.design.R
import com.github.kr328.clash.design.adapter.PopupListAdapter
import com.github.kr328.clash.design.util.getPixels
import com.github.kr328.clash.design.util.measureWidth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.reflect.KMutableProperty0

interface SelectableListPreference<T> : ClickablePreference {
    var selected: Int

    var listener: OnChangedListener?
}

fun <T> PreferenceScreen.selectableList(
    value: KMutableProperty0<T>,
    values: Array<T>,
    valuesText: Array<Int>,
    @StringRes title: Int,
    @DrawableRes icon: Int? = null,
    configure: SelectableListPreference<T>.() -> Unit = {},
): SelectableListPreference<T> {
    var activePopup: ListPopupWindow? = null

    coroutineContext[Job]?.invokeOnCompletion {
        val dismiss = {
            runCatching { activePopup?.dismiss() }
            activePopup = null
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            dismiss()
        } else {
            root.post(dismiss)
        }
    }

    val impl = object : SelectableListPreference<T>, ClickablePreference by clickable(title, icon) {
        override var selected: Int = -1
            set(value) {
                field = value

                if (value in valuesText.indices) {
                    this.summary = context.getText(valuesText[value])
                }
            }
        override var listener: OnChangedListener? = null
    }

    impl.configure()

    launch(Dispatchers.Main) {
        val initial = withContext(Dispatchers.IO) {
            value.get()
        }

        val index = values.indexOf(initial)
        if (index in valuesText.indices) {
            impl.selected = index
        } else {
            impl.selected = -1
            impl.summary = initial?.toString() ?: ""
        }

        impl.clicked {
            activePopup?.dismiss()
            activePopup = popupSelectMenu(impl, value, valuesText.map { context.getText(it) }, values) {
                activePopup = null
            }
        }
    }

    return impl
}

private fun <T> PreferenceScreen.popupSelectMenu(
    impl: SelectableListPreference<T>,
    value: KMutableProperty0<T>,
    valuesText: List<CharSequence>,
    values: Array<T>,
    onDismiss: () -> Unit,
): ListPopupWindow? {
    val activity = context as? Activity
    if (activity != null && (activity.isFinishing || activity.isDestroyed)) {
        return null
    }

    return ListPopupWindow(context).apply {
        val adapter = PopupListAdapter(
            context,
            valuesText,
            impl.selected,
        )

        setAdapter(adapter)

        anchorView = impl.view

        width = adapter.measureWidth(context)
            .coerceAtLeast(context.getPixels(R.dimen.dialog_menu_min_width))

        isModal = true

        horizontalOffset = context.getPixels(R.dimen.item_header_component_size) +
                context.getPixels(R.dimen.item_header_margin) * 2

        setOnDismissListener {
            onDismiss()
        }

        setOnItemClickListener { _, _, position, _ ->
            dismiss()

            launch(Dispatchers.Main) {
                withContext(Dispatchers.IO) {
                    value.set(values[position])
                }

                impl.selected = position
                impl.listener?.onChanged()
            }
        }

        show()
    }
}