package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice
import kotlinx.serialization.Serializable

@Serializable
data class Rule(val type: String = "", val payload: String = "", val proxy: String = "") : Parcelable {
    override fun describeContents() = 0
    override fun writeToParcel(p: Parcel, flags: Int) { p.writeString(type); p.writeString(payload); p.writeString(proxy) }
    companion object CREATOR : Parcelable.Creator<Rule> {
        override fun createFromParcel(p: Parcel) = Rule(p.readString() ?: "", p.readString() ?: "", p.readString() ?: "")
        override fun newArray(size: Int) = arrayOfNulls<Rule>(size)
    }
}

class RuleList(data: List<Rule>) : List<Rule> by data, Parcelable {
    constructor(parcel: Parcel) : this(Rule.createListFromParcelSlice(parcel, 0, 100))
    override fun describeContents() = 0
    override fun writeToParcel(p: Parcel, flags: Int) = writeToParcelSlice(p, flags)
    companion object CREATOR : Parcelable.Creator<RuleList> {
        override fun createFromParcel(p: Parcel) = RuleList(p)
        override fun newArray(size: Int) = arrayOfNulls<RuleList>(size)
    }
}
