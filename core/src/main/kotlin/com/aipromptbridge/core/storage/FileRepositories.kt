package com.aipromptbridge.core.storage

import com.aipromptbridge.core.profile.ConnectionProfile
import com.aipromptbridge.core.profile.ProfileRepository
import com.aipromptbridge.core.profile.ProfilesFile
import com.aipromptbridge.core.prompt.PromptsConfig
import com.aipromptbridge.core.prompt.PromptsRepository
import java.io.File

/**
 * File-backed repositories written against plain java.io.File, so they live in :core and are unit-tested on the JVM.
 * The Android app just passes `context.filesDir`-based files.
 *
 * A missing file means "no data" (first run). An unreadable one is moved aside as `<name>.corrupt` and then also means
 * "no data", so it is never overwritten without a trace. Saving something equal to what is already stored writes nothing.
 */
class FileProfileRepository(private val file: File) : ProfileRepository {
    /**
     * The parsed file, kept after the first read: a request resolves its profile (profiles + active name) every time, and
     * this process is the only writer, so re-reading and re-parsing the JSON for each call bought nothing.
     */
    private var cache: ProfilesFile? = null

    private fun read(): ProfilesFile =
        cache ?: (file.readJsonOrNull(ProfilesFile.serializer()) ?: ProfilesFile()).also { cache = it }

    @Synchronized
    override fun profiles(): List<ConnectionProfile> = read().profiles

    @Synchronized
    override fun activeProfileName(): String? = read().active

    @Synchronized
    override fun save(profiles: List<ConnectionProfile>, activeName: String?) {
        val data = ProfilesFile(activeName, profiles)
        if (data == read()) return
        file.writeTextAtomically(CoreJson.json.encodeToString(ProfilesFile.serializer(), data))
        cache = data
    }
}

class FilePromptsRepository(private val file: File) : PromptsRepository {
    @Synchronized
    override fun load(): PromptsConfig? = file.readJsonOrNull(PromptsConfig.serializer())

    @Synchronized
    override fun save(config: PromptsConfig) {
        file.writeTextAtomically(CoreJson.json.encodeToString(PromptsConfig.serializer(), config))
    }
}
