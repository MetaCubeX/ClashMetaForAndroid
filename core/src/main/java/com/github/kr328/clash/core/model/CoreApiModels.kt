package com.github.kr328.clash.core.model

import android.os.Parcel
import android.os.Parcelable
import com.github.kr328.clash.common.util.createListFromParcelSlice
import com.github.kr328.clash.common.util.writeToParcelSlice
import com.github.kr328.clash.core.util.Parcelizer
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
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<ConnectionItem> {
        override fun createFromParcel(parcel: Parcel): ConnectionItem =
            Parcelizer.decodeFromParcel(serializer(), parcel)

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

@Serializable
data class CoreMemoryInfo(
    val inuse: Long = 0L,
    val heapAlloc: Long = 0L,
    val heapInuse: Long = 0L,
    val sys: Long = 0L,
    val goroutines: Int = 0,
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<CoreMemoryInfo> {
        override fun createFromParcel(parcel: Parcel): CoreMemoryInfo =
            Parcelizer.decodeFromParcel(serializer(), parcel)

        override fun newArray(size: Int): Array<CoreMemoryInfo?> = arrayOfNulls(size)
    }
}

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
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RuleInfo> {
        override fun createFromParcel(parcel: Parcel): RuleInfo =
            Parcelizer.decodeFromParcel(serializer(), parcel)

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

@Serializable
data class DnsAnswer(
    val name: String = "",
    val type: String = "",
    val ttl: Long = 0L,
    val data: String = "",
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<DnsAnswer> {
        override fun createFromParcel(parcel: Parcel): DnsAnswer =
            Parcelizer.decodeFromParcel(serializer(), parcel)

        override fun newArray(size: Int): Array<DnsAnswer?> = arrayOfNulls(size)
    }
}

@Serializable
data class DnsQueryResult(
    val status: Int = -1,
    val rcode: String = "",
    val answers: List<DnsAnswer> = emptyList(),
    val error: String = "",
) : Parcelable {
    override fun writeToParcel(parcel: Parcel, flags: Int) {
        Parcelizer.encodeToParcel(serializer(), parcel, this)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<DnsQueryResult> {
        override fun createFromParcel(parcel: Parcel): DnsQueryResult =
            Parcelizer.decodeFromParcel(serializer(), parcel)

        override fun newArray(size: Int): Array<DnsQueryResult?> = arrayOfNulls(size)
    }
}
