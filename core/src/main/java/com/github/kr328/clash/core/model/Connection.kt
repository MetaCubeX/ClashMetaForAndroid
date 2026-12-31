package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice
import kotlinx.serialization.Serializable

@Serializable
data class ConnectionItem(
    val id: String = "",
    val network: String = "",
    val type: String = "",
    val host: String = "",
    val destinationIP: String = "",
    val destinationPort: Int = 0,
    val sourceIP: String = "",
    val sourcePort: Int = 0,
    val process: String = "",
    val rule: String = "",
    val rulePayload: String = "",
    val chains: List<String> = emptyList(),
    val upload: Long = 0L,
    val download: Long = 0L,
    val start: Long = 0L,
) : Parcelable {
    val displayTarget: String
        get() {
            val addr = host.ifBlank { destinationIP }
            if (destinationPort <= 0) return addr
            val formattedAddr = if (addr.contains(':') && !addr.startsWith('[')) "[$addr]" else addr
            return "$formattedAddr:$destinationPort"
        }

    val displayChain: String
        get() = chains.asReversed().joinToString(" → ")

    val displayRule: String
        get() = if (rulePayload.isBlank()) rule else "$rule ($rulePayload)"

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(id)
        parcel.writeString(network)
        parcel.writeString(type)
        parcel.writeString(host)
        parcel.writeString(destinationIP)
        parcel.writeInt(destinationPort)
        parcel.writeString(sourceIP)
        parcel.writeInt(sourcePort)
        parcel.writeString(process)
        parcel.writeString(rule)
        parcel.writeString(rulePayload)
        parcel.writeStringList(chains)
        parcel.writeLong(upload)
        parcel.writeLong(download)
        parcel.writeLong(start)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<ConnectionItem> {
        override fun createFromParcel(parcel: Parcel): ConnectionItem = ConnectionItem(
            id = parcel.readString().orEmpty(),
            network = parcel.readString().orEmpty(),
            type = parcel.readString().orEmpty(),
            host = parcel.readString().orEmpty(),
            destinationIP = parcel.readString().orEmpty(),
            destinationPort = parcel.readInt(),
            sourceIP = parcel.readString().orEmpty(),
            sourcePort = parcel.readInt(),
            process = parcel.readString().orEmpty(),
            rule = parcel.readString().orEmpty(),
            rulePayload = parcel.readString().orEmpty(),
            chains = parcel.createStringArrayList() ?: emptyList(),
            upload = parcel.readLong(),
            download = parcel.readLong(),
            start = parcel.readLong(),
        )

        override fun newArray(size: Int): Array<ConnectionItem?> = arrayOfNulls(size)
    }
}

@Serializable
data class ConnectionSnapshot(
    val downloadTotal: Long = 0L,
    val uploadTotal: Long = 0L,
    val memory: Long = 0L,
    val connections: List<ConnectionItem> = emptyList(),
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeLong(downloadTotal)
        parcel.writeLong(uploadTotal)
        parcel.writeLong(memory)
        connections.writeToParcelSlice(parcel, flags)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<ConnectionSnapshot> {
        override fun createFromParcel(parcel: Parcel): ConnectionSnapshot {
            val downloadTotal = parcel.readLong()
            val uploadTotal = parcel.readLong()
            val memory = parcel.readLong()
            val connections = ConnectionItem.createListFromParcelSlice(parcel, 0, 50)
            return ConnectionSnapshot(downloadTotal, uploadTotal, memory, connections)
        }

        override fun newArray(size: Int): Array<ConnectionSnapshot?> = arrayOfNulls(size)
    }
}