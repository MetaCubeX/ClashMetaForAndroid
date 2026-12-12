package com.github.kr328.clash.design.preference

import android.view.View
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.github.kr328.clash.common.compat.getDrawableCompat
import com.github.kr328.clash.design.databinding.PreferenceClickableBinding
import com.github.kr328.clash.design.util.layoutInflater

interface ClickablePreference : Preference {
    val title: CharSequence
    var summary: CharSequence?

    fun clicked(clicked: () -> Unit)
}

fun PreferenceScreen.clickable(
    @StringRes title: Int,
    @DrawableRes icon: Int? = null,
    @StringRes summary: Int? = null,
    configure: ClickablePreference.() -> Unit = {}
): ClickablePreference {
    val binding = PreferenceClickableBinding
        .inflate(context.layoutInflater, root, false)

    val impl = object : ClickablePreference {
        override val title: CharSequence
            get() = binding.titleView.text
        override var summary: CharSequence?
            get() = binding.summaryView.text
            set(value) {
                binding.summaryView.text = value
                binding.summaryView.visibility = if (value == null) View.GONE else View.VISIBLE
            }
        override val view: View
            get() = binding.root

        override fun clicked(clicked: () -> Unit) {
            binding.root.setOnClickListener {
                clicked()
            }
        }
    }

    binding.titleView.text = context.getText(title)
    if (icon != null) {
        binding.iconView.background = context.getDrawableCompat(icon)
        binding.iconView.visibility = if (binding.iconView.background == null) View.GONE else View.VISIBLE
    }
    impl.summary = summary?.let { context.getText(it) }
    impl.configure()

    addElement(binding.root)

    return impl
}