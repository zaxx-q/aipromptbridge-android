package com.aipromptbridge.core.storage

import com.aipromptbridge.core.settings.AppSettings
import com.aipromptbridge.core.settings.SettingsRepository
import java.io.File

/** settings.json. A missing or unreadable file simply means "all defaults". */
class FileSettingsRepository(private val file: File) : SettingsRepository {
    @Synchronized
    override fun load(): AppSettings = file.readJsonOrNull(AppSettings.serializer()) ?: AppSettings()

    @Synchronized
    override fun save(settings: AppSettings) {
        file.writeTextAtomically(CoreJson.json.encodeToString(AppSettings.serializer(), settings))
    }
}
