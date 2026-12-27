package com.github.kr328.clash.design.model

import java.util.*

data class LogFile(val fileName: String, val date: Date) {
    companion object {
        private val REGEX_FILE = Regex("clash-(\\d+).log")
        private const val FORMAT_FILE_NAME = "clash-%d.log"

        fun parseFromFileName(fileName: String): LogFile? {
            return REGEX_FILE.matchEntire(fileName)?.run {
                val timestamp = groupValues[1].toLongOrNull() ?: return null
                LogFile(fileName, Date(timestamp))
            }
        }

        fun generate(): LogFile {
            val current = Date()
            val fileName = String.format(Locale.US, FORMAT_FILE_NAME, current.time)

            return LogFile(fileName, current)
        }
    }
}