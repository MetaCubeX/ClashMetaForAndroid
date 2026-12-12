package com.github.kr328.clash.common.store

import android.content.SharedPreferences
import androidx.core.content.edit
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class Store(private val preferences: SharedPreferences) {
    private fun <T> delegate(
        read: SharedPreferences.() -> T,
        write: SharedPreferences.Editor.(T) -> Unit
    ): ReadWriteProperty<Any?, T> = object : ReadWriteProperty<Any?, T> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = preferences.read()

        override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
            preferences.edit { write(value) }
        }
    }

    fun int(key: String, defaultValue: Int) = delegate(
        { getInt(key, defaultValue) },
        { putInt(key, it) }
    )

    fun long(key: String, defaultValue: Long) = delegate(
        { getLong(key, defaultValue) },
        { putLong(key, it) }
    )

    fun string(key: String, defaultValue: String) = delegate(
        { getString(key, defaultValue)!! },
        { putString(key, it) }
    )

    fun stringSet(key: String, defaultValue: Set<String>) = delegate<Set<String>>(
        { getStringSet(key, defaultValue)!! },
        { putStringSet(key, it) }
    )

    fun boolean(key: String, defaultValue: Boolean) = delegate(
        { getBoolean(key, defaultValue) },
        { putBoolean(key, it) }
    )

    fun <T : Enum<T>> enum(key: String, defaultValue: T, values: Array<T>) = delegate(
        {
            val name = getString(key, defaultValue.name)!!
            values.find { it.name == name } ?: defaultValue
        },
        { putString(key, it.name) }
    )

    fun <T> typedString(key: String, from: (String) -> T?, to: (T?) -> String) = delegate(
        { from(getString(key, to(null))!!) },
        { putString(key, to(it)) }
    )
}
