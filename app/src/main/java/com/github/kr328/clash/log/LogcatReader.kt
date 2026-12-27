package com.github.kr328.clash.log

import android.content.Context
import com.github.kr328.clash.core.model.LogMessage
import com.github.kr328.clash.design.model.LogFile
import com.github.kr328.clash.util.logsDir
import java.io.BufferedReader
import java.io.FileReader
import java.util.*

class LogcatReader(context: Context, file: LogFile) : AutoCloseable {
    private val reader = BufferedReader(FileReader(context.logsDir.resolve(file.fileName)))

    override fun close() {
        reader.close()
    }

    fun readAll(): List<LogMessage> {
        var lastTime = Date(0)
        val levelsByName = LogMessage.Level.values().associateBy { it.name }
        return reader.lineSequence()
            .map { it.trim() }
            .filter { !it.startsWith("#") }
            .map { line ->
                val parts = line.split(":", limit = 3)
                val parsedTime = if (parts.size == 3) parts[0].toLongOrNull() else null
                val parsedLevel = if (parts.size == 3) levelsByName[parts[1]] else null
                if (parsedTime != null && parsedLevel != null) {
                    val time = Date(parsedTime)
                    lastTime = time
                    LogMessage(
                        time = time,
                        level = parsedLevel,
                        message = parts[2]
                    )
                } else {
                    LogMessage(
                        time = lastTime,
                        level = LogMessage.Level.Warning,
                        message = line
                    )
                }
            }
            .toList()
    }
}