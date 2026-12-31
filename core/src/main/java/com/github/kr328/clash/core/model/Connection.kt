package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice
import kotlinx.serialization.Serializable

@Serializable
data class Connection(
    val id: String = "", val network: String = "", val type: String = "",
    val host: String = "", val source: String = "", val chains: List<String> = emptyList(),
    val rule: String = "", val rulePayload: String = "", val upload: Long = 0L,
    val download: Long = 0L, val startMs: Long = 0L, val process: String = "",
) : Parcelable {
    override fun describeContents() = 0
    override fun writeToParcel(p: Parcel, flags: Int) {
        p.writeString(id); p.writeString(network); p.writeString(type); p.writeString(host)
        p.writeString(source); p.writeStringList(chains); p.writeString(rule); p.writeString(rulePayload)
        p.writeLong(upload); p.writeLong(download); p.writeLong(startMs); p.writeString(process)
    }
    companion object CREATOR : Parcelable.Creator<Connection> {
        override fun createFromParcel(p: Parcel) = Connection(
            p.readString() ?: "", p.readString() ?: "", p.readString() ?: "", p.readString() ?: "",
            p.readString() ?: "", p.createStringArrayList() ?: emptyList(), p.readString() ?: "",
            p.readString() ?: "", p.readLong(), p.readLong(), p.readLong(), p.readString() ?: "",
        )
        override fun newArray(size: Int) = arrayOfNulls<Connection>(size)
    }
}

@Serializable
data class ConnectionsSnapshot(
    val uploadTotal: Long = 0L, val downloadTotal: Long = 0L, val connections: List<Connection> = emptyList(),
) : Parcelable {
    override fun describeContents() = 0
    override fun writeToParcel(p: Parcel, flags: Int) {
        p.writeLong(uploadTotal); p.writeLong(downloadTotal); connections.writeToParcelSlice(p, flags)
    }
    companion object CREATOR : Parcelable.Creator<ConnectionsSnapshot> {
        override fun createFromParcel(p: Parcel) =
            ConnectionsSnapshot(p.readLong(), p.readLong(), Connection.createListFromParcelSlice(p, 0, 50))
        override fun newArray(size: Int) = arrayOfNulls<ConnectionsSnapshot>(size)
    }
}
