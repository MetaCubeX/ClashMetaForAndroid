package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice

fun formatHostPort(host: String, port: Int): String {
    val addr = host.trim()
    if (addr.isEmpty() || port <= 0) return addr
    return "${if (addr.contains(':') && !addr.startsWith('[')) "[$addr]" else addr}:$port"
}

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
        get() = formatHostPort(host.trim().ifEmpty { destinationIP }, destinationPort)

    val displayChain: String
        get() = chains.asReversed().joinToString(" → ")

    val displayRule: String
        get() = if (rulePayload.isBlank()) rule else "$rule ($rulePayload)"

    fun hasSameMetadata(other: ConnectionItem): Boolean =
        host == other.host && destinationIP == other.destinationIP && destinationPort == other.destinationPort &&
            sourceIP == other.sourceIP && sourcePort == other.sourcePort &&
            network == other.network && type == other.type && process == other.process &&
            rule == other.rule && rulePayload == other.rulePayload &&
            chains == other.chains && start == other.start

    override fun writeToParcel(parcel: Parcel, flags: Int) = with(parcel) {
        writeString(id); writeString(network); writeString(type); writeString(host)
        writeString(destinationIP); writeInt(destinationPort)
        writeString(sourceIP); writeInt(sourcePort)
        writeString(process); writeString(rule); writeString(rulePayload)
        writeStringList(chains); writeLong(upload); writeLong(download); writeLong(start)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<ConnectionItem> {
        override fun createFromParcel(p: Parcel): ConnectionItem = ConnectionItem(
            id = p.readString().orEmpty(), network = p.readString().orEmpty(), type = p.readString().orEmpty(),
            host = p.readString().orEmpty(), destinationIP = p.readString().orEmpty(), destinationPort = p.readInt(),
            sourceIP = p.readString().orEmpty(), sourcePort = p.readInt(), process = p.readString().orEmpty(),
            rule = p.readString().orEmpty(), rulePayload = p.readString().orEmpty(),
            chains = p.createStringArrayList() ?: emptyList(),
            upload = p.readLong(), download = p.readLong(), start = p.readLong(),
        )

        override fun newArray(size: Int): Array<ConnectionItem?> = arrayOfNulls(size)
    }
}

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
        override fun createFromParcel(p: Parcel): ConnectionSnapshot = ConnectionSnapshot(
            downloadTotal = p.readLong(),
            uploadTotal = p.readLong(),
            memory = p.readLong(),
            connections = ConnectionItem.createListFromParcelSlice(p, 0, 50),
        )

        override fun newArray(size: Int): Array<ConnectionSnapshot?> = arrayOfNulls(size)
    }
}
