package com.github.kr328.clash.common.util

import android.os.Binder
import android.os.Parcel
import android.os.Parcelable

private const val MAX_SLICE_REPLY_BYTES = 192 * 1024

private class SliceParcelableListBpBinder(val list: List<Parcelable>, val flags: Int) : Binder() {
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, tFlags: Int): Boolean {
        when (code) {
            TRANSACTION_GET_ITEMS -> {
                reply ?: return false

                val offset = data.readInt()
                val chunk = data.readInt()

                reply.writeNoException()

                if (offset < 0 || offset >= list.size || chunk <= 0) {
                    reply.writeInt(0)
                    return true
                }

                val end = (offset + chunk.toLong()).coerceAtMost(list.size.toLong()).toInt()
                val countPos = reply.dataPosition()
                reply.writeInt(0)

                var written = 0
                for (i in offset until end) {
                    list[i].writeToParcel(reply, flags)
                    written++
                    if (reply.dataSize() >= MAX_SLICE_REPLY_BYTES) {
                        break
                    }
                }

                val endPos = reply.dataPosition()
                reply.setDataPosition(countPos)
                reply.writeInt(written)
                reply.setDataPosition(endPos)

                return true
            }
        }

        return super.onTransact(code, data, reply, flags)
    }

    companion object {
        const val TRANSACTION_GET_ITEMS = 10
    }
}

fun <T : Parcelable> List<T>.writeToParcelSlice(parcel: Parcel, flags: Int) {
    if (isEmpty()) {
        parcel.writeInt(0)
        return
    }

    val bp = SliceParcelableListBpBinder(this, flags)

    parcel.writeInt(size)
    parcel.writeStrongBinder(bp)
}

fun <T : Parcelable> Parcelable.Creator<T>.createListFromParcelSlice(
    parcel: Parcel,
    flags: Int,
    chunk: Int,
): List<T> {
    val total = parcel.readInt()
    if (total <= 0) {
        return emptyList()
    }

    val remote = parcel.readStrongBinder() ?: return emptyList()
    val result = ArrayList<T>(total)

    var offset = 0

    while (offset < total) {
        val data = Parcel.obtain()
        val reply = Parcel.obtain()

        try {
            data.writeInt(offset)
            data.writeInt(chunk)

            if (!remote.transact(
                    SliceParcelableListBpBinder.TRANSACTION_GET_ITEMS,
                    data,
                    reply,
                    flags
                )
            ) {
                break
            }

            reply.readException()

            val size = reply.readInt()
            if (size <= 0) {
                break
            }

            repeat(size) {
                result.add(createFromParcel(reply))
            }

            offset += size
        } finally {
            data.recycle()
            reply.recycle()
        }
    }

    return result
}