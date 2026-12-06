package org.scrib.transcriber

import java.util.Locale

internal fun supportsExternalFile(scheme: String?, type: String?): Boolean {
    if (scheme != "content") return false
    val mime = type?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT) ?: return false
    return mime == "application/ogg" ||
        (mime.startsWith("audio/") && mime.length > 6) ||
        (mime.startsWith("video/") && mime.length > 6)
}
