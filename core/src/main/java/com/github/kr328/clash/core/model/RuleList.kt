package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice

/** Transferred in chunks, as a profile may hold more rules than fit into one transaction. */
class RuleList(data: List<Rule>) : List<Rule> by data, Parcelable {
    constructor(parcel: Parcel) : this(Rule.createListFromParcelSlice(parcel, 0, 256))

    override fun describeContents(): Int {
        return 0
    }

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        return writeToParcelSlice(parcel, flags)
    }

    companion object CREATOR : Parcelable.Creator<RuleList> {
        override fun createFromParcel(parcel: Parcel): RuleList {
            return RuleList(parcel)
        }

        override fun newArray(size: Int): Array<RuleList?> {
            return arrayOfNulls(size)
        }
    }
}
