package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice

data class RuleInfo(
    val index: Int = 0,
    val type: String = "",
    val payload: String = "",
    val proxy: String = "",
    val size: Int = -1,
    val disabled: Boolean = false,
    val hitCount: Long = 0L,
    val missCount: Long = 0L,
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) = with(parcel) {
        writeInt(index); writeString(type); writeString(payload); writeString(proxy)
        writeInt(size); writeByte(if (disabled) 1 else 0); writeLong(hitCount); writeLong(missCount)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RuleInfo> {
        override fun createFromParcel(p: Parcel): RuleInfo = RuleInfo(
            index = p.readInt(), type = p.readString().orEmpty(), payload = p.readString().orEmpty(),
            proxy = p.readString().orEmpty(), size = p.readInt(), disabled = p.readByte() != 0.toByte(),
            hitCount = p.readLong(), missCount = p.readLong(),
        )

        override fun newArray(size: Int): Array<RuleInfo?> = arrayOfNulls(size)
    }
}

data class RuleList(
    val rules: List<RuleInfo> = emptyList(),
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) = rules.writeToParcelSlice(parcel, flags)

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RuleList> {
        override fun createFromParcel(p: Parcel): RuleList =
            RuleList(RuleInfo.createListFromParcelSlice(p, 0, 100))

        override fun newArray(size: Int): Array<RuleList?> = arrayOfNulls(size)
    }
}
