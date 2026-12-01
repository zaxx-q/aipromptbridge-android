package com.aipromptbridge.core.storage

import java.io.File
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** Shared JSON configuration for everything persisted by the app. */
object CoreJson {
    val json: Json = Json {
        ignoreUnknownKeys = true   // forward compatible: newer files can be read by older builds
        encodeDefaults = true
        prettyPrint = true
    }
}

/** Writes via a temp file + rename so a crash mid-write cannot leave a half-written JSON file. */
internal fun File.writeTextAtomically(text: String) {
    parentFile?.mkdirs()
    val tmp = File(parentFile, "$name.tmp")
    tmp.writeText(text, Charsets.UTF_8)
    if (!tmp.renameTo(this)) {
        writeText(text, Charsets.UTF_8)
        tmp.delete()
    }
}

/**
 * Reads and decodes this JSON file. Returns null when the file does not exist (first run).
 *
 * A file that exists but cannot be decoded is NOT silently overwritten later: it is moved aside as `<name>.corrupt`
 * (see [quarantineCorrupt]) so the user's data can still be recovered by hand, and null is returned.
 */
internal fun <T> File.readJsonOrNull(serializer: KSerializer<T>): T? {
    if (!exists()) return null
    return try {
        CoreJson.json.decodeFromString(serializer, readText(Charsets.UTF_8))
    } catch (e: SerializationException) {
        quarantineCorrupt()
        null
    }
}

/** Renames this file to `<name>.corrupt`, replacing an older quarantined copy. Best effort: never throws. */
internal fun File.quarantineCorrupt() {
    val aside = File(parentFile, "$name.corrupt")
    aside.delete()
    renameTo(aside)
}
