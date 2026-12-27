package com.github.kr328.clash.design.preference

interface NullableTextAdapter<T> {
    fun from(value: T): String?
    fun to(text: String?): T

    companion object {
        val Port = object : NullableTextAdapter<Int?> {
            override fun from(value: Int?): String? {
                if (value == null) return null

                return if (value > 0) value.toString() else ""
            }

            override fun to(text: String?): Int? {
                if (text == null) return null

                return text.trim().toIntOrNull()?.takeIf { it in 0..65535 } ?: 0
            }
        }

        val PositiveInt = object : NullableTextAdapter<Int?> {
            override fun from(value: Int?): String? {
                if (value == null) return null

                return if (value > 0) value.toString() else ""
            }

            override fun to(text: String?): Int? {
                if (text.isNullOrBlank()) return null

                return text.trim().toIntOrNull()?.takeIf { it > 0 }
            }
        }

        val String = object : NullableTextAdapter<String?> {
            override fun from(value: String?): String? {
                return value
            }

            override fun to(text: String?): String? {
                return text
            }
        }

        val NonEmptyString = object : NullableTextAdapter<String?> {
            override fun from(value: String?): String? {
                return value
            }

            override fun to(text: String?): String? {
                return text?.trim()?.takeIf { it.isNotEmpty() }
            }
        }
    }
}

interface TextAdapter<T> {
    fun from(value: T): String
    fun to(text: String): T

    companion object {
        val String = object : TextAdapter<String> {
            override fun from(value: String): String {
                return value
            }

            override fun to(text: String): String {
                return text
            }
        }
    }
}