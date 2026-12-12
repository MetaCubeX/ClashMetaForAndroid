package com.github.kr328.clash.common.util

import android.content.Intent
import android.net.Uri
import java.util.UUID

fun Intent.grantPermissions(): Intent =
    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

val Intent.fileName: String?
    get() = data?.takeIf { it.scheme == "file" }?.schemeSpecificPart

val Intent.uuid: UUID?
    get() = data?.takeIf { it.scheme == "uuid" }?.schemeSpecificPart?.let(UUID::fromString)

fun Intent.setUUID(uuid: UUID): Intent =
    setData(Uri.fromParts("uuid", uuid.toString(), null))

fun Intent.setFileName(fileName: String): Intent =
    setData(Uri.fromParts("file", fileName, null))
