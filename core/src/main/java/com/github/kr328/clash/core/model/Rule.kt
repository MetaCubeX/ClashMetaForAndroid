package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.core.util.Parcelizer
import kotlinx.serialization.Serializable

@Serializable
data class Rule(
    val type: String = "",
    val payload: String = "",
    val target: String = "",
    val params: List<String> = emptyList(),
) : Parcelable {
    /** Which rules of a profile to list. */
    enum class Scope {
        /** The `rules` section. */
        Rules,

        /** One list of the `sub-rules` section, by name. */
        SubRules,

        /** The content of one rule provider, by name. */
        RuleProvider,
    }

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int {
        return 0
    }

    companion object CREATOR : Parcelable.Creator<Rule> {
        override fun createFromParcel(parcel: Parcel): Rule {
            return Parcelizer.decodeFromParcel(serializer(), parcel)
        }

        override fun newArray(size: Int): Array<Rule?> {
            return arrayOfNulls(size)
        }
    }
}
