package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.core.util.Parcelizer
import kotlinx.serialization.Serializable

/** The first rule of a list matching a connection. */
@Serializable
data class RuleMatch(
    /** Index in the rule list, -1 when no rule matches. */
    val index: Int,
    /** The policy the connection would use. */
    val target: String,
    /** Some rules could not be evaluated, e.g. a rule set not downloaded. */
    val incomplete: Boolean,
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int {
        return 0
    }

    companion object CREATOR : Parcelable.Creator<RuleMatch> {
        override fun createFromParcel(parcel: Parcel): RuleMatch {
            return Parcelizer.decodeFromParcel(serializer(), parcel)
        }

        override fun newArray(size: Int): Array<RuleMatch?> {
            return arrayOfNulls(size)
        }
    }
}
