package com.github.kr328.clash.design.preference

import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.kr328.clash.common.compat.getDrawableCompat
import com.github.kr328.clash.design.databinding.PreferenceSwitchBinding
import com.github.kr328.clash.design.util.layoutInflater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.reflect.KMutableProperty0

interface SwitchPreference : Preference {
    var listener: OnChangedListener?
}

fun PreferenceScreen.switch(
    value: KMutableProperty0<Boolean>,
    @DrawableRes icon: Int? = null,
    @StringRes title: Int,
    @StringRes summary: Int? = null,
    configure: SwitchPreference.() -> Unit = {},
): SwitchPreference {
    val binding = PreferenceSwitchBinding
        .inflate(context.layoutInflater, root, false)

    val impl = object : SwitchPreference {
        override val view: View
            get() = binding.root
        override var listener: OnChangedListener? = null
    }

    if (icon != null) binding.iconView.background = context.getDrawableCompat(icon)
    binding.titleView.text = context.getString(title)
    if (summary != null) binding.summaryView.text = context.getString(summary)

    impl.configure()

    addElement(binding.root)

    launch(Dispatchers.Main) {
        val initialValue = withContext(Dispatchers.IO) {
            value.get()
        }

        binding.switchView.apply {
            isChecked = initialValue

            binding.root.setOnClickListener {
                isChecked = !isChecked

                this@switch.launch(Dispatchers.Main) {
                    withContext(Dispatchers.IO) {
                        value.set(isChecked)
                    }

                    impl.listener?.onChanged()
                }
            }
        }
    }

    return impl
}