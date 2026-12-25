package com.github.kr328.clash.service.util

import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

internal const val EXTRA_SAME_BUNDLE = "same-bundle"

// Compare local inputs, never the download URL or the main YAML alone.
// Missing, unstable or unreadable inputs always take the normal load path.
internal object ProfileRevision {
    fun read(dir: File, vararg fields: String?): ByteArray? = try {
        val hash = MessageDigest.getInstance("SHA-256")
        val sink = object : OutputStream() {
            override fun write(b: Int) = Unit
            override fun write(b: ByteArray, off: Int, len: Int) = Unit
        }
        val out = DataOutputStream(DigestOutputStream(sink, hash))
        fun visit(file: File, depth: Int) {
            require(depth <= 32 && file.canonicalFile == file)
            if (depth > 0) out.writeUTF(file.name)
            if (file.isDirectory) {
                val children = requireNotNull(file.listFiles()).sortedBy { it.name }
                out.writeInt(children.size)
                children.forEach { visit(it, depth + 1) }
            } else {
                require(file.isFile)
                val size = file.length()
                val time = file.lastModified()
                out.writeInt(-1)
                out.writeLong(size)
                require(file.inputStream().use { it.copyTo(out) } == size)
                require(file.length() == size && file.lastModified() == time)
            }
        }
        require(dir.resolve("config.yaml").isFile)
        fields.forEach {
            out.writeBoolean(it != null)
            if (it != null) out.writeUTF(it)
        }
        visit(dir.canonicalFile, 0)
        hash.digest()
    } catch (_: Exception) {
        null
    }

    // ProfileReceiver schedules the next update from config.yaml's mtime.
    // Keep provider files and their independent refresh clocks untouched.
    fun refreshIfEqual(current: File, candidate: File, now: Long): Boolean {
        val old = read(current) ?: return false
        if (!old.contentEquals(read(candidate))) return false
        val main = current.resolve("config.yaml")
        return try {
            main.setLastModified(now) && main.lastModified() in (now - 2000)..now
        } catch (_: SecurityException) {
            false
        }
    }

    fun valid(expire: Long, now: Long) = expire == 0L || expire > now

    fun reuse(
        refresh: Boolean, loaded: ByteArray?, candidate: ByteArray?,
        expire: Long, now: Long, liveGroups: () -> List<String>
    ): Boolean {
        if (!refresh || loaded == null || !loaded.contentEquals(candidate) || !valid(expire, now))
            return false

        // A reset loads the default configuration, with no user groups.
        return try {
            liveGroups().any { it != "GLOBAL" }
        } catch (_: Exception) {
            false
        }
    }
}
