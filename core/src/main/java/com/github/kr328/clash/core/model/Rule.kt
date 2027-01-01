package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice
import kotlinx.serialization.Serializable

@Serializable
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
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeInt(index)
        parcel.writeString(type)
        parcel.writeString(payload)
        parcel.writeString(proxy)
        parcel.writeInt(size)
        parcel.writeByte(if (disabled) 1 else 0)
        parcel.writeLong(hitCount)
        parcel.writeLong(missCount)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RuleInfo> {
        override fun createFromParcel(parcel: Parcel): RuleInfo = RuleInfo(
            index = parcel.readInt(),
            type = parcel.readString().orEmpty(),
            payload = parcel.readString().orEmpty(),
            proxy = parcel.readString().orEmpty(),
            size = parcel.readInt(),
            disabled = parcel.readByte() != 0.toByte(),
            hitCount = parcel.readLong(),
            missCount = parcel.readLong(),
        )

        override fun newArray(size: Int): Array<RuleInfo?> = arrayOfNulls(size)
    }
}

@Serializable
data class RuleList(
    val rules: List<RuleInfo> = emptyList(),
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        rules.writeToParcelSlice(parcel, flags)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RuleList> {
        override fun createFromParcel(parcel: Parcel): RuleList =
            RuleList(RuleInfo.createListFromParcelSlice(parcel, 0, 100))

        override fun newArray(size: Int): Array<RuleList?> = arrayOfNulls(size)
    }
}