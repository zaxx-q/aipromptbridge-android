package com.aipromptbridge

import android.content.Context
import android.content.pm.ApplicationInfo
import android.util.Log
import com.aipromptbridge.core.engine.AiEngine
import com.aipromptbridge.core.history.HistoryRecorder
import com.aipromptbridge.core.history.HistoryRepository
import com.aipromptbridge.core.history.HistoryService
import com.aipromptbridge.core.http.HttpTransport
import com.aipromptbridge.core.keys.KeyPoolRegistry
import com.aipromptbridge.core.keys.KeyRepository
import com.aipromptbridge.core.profile.ProfileRepository
import com.aipromptbridge.core.prompt.PromptCatalog
import com.aipromptbridge.core.session.SessionRepository
import com.aipromptbridge.core.settings.SettingsStore
import com.aipromptbridge.core.storage.EncryptedFileKeyRepository
import com.aipromptbridge.core.storage.FileHistoryRepository
import com.aipromptbridge.core.storage.FileProfileRepository
import com.aipromptbridge.core.storage.FilePromptsRepository
import com.aipromptbridge.core.storage.FileSessionRepository
import com.aipromptbridge.core.storage.FileSettingsRepository
import com.aipromptbridge.data.KeystoreSecretCipher
import com.aipromptbridge.data.UrlConnectionTransport
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Wires :core to Android. Everything here is lazy so process start stays fast and nothing touches the disk
 * until a feature needs it ([warmUp] then pre-loads the two files every screen needs, off the main thread).
 * Features obtain it via `(application as AipbApp).container`.
 *
 * Adding a feature that needs new shared services? Add them here.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val dir: File get() = appContext.filesDir

    /** Outlives any screen, so a save started just before the user navigates away is never cancelled half way. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Loads, on a background thread right after process start, the two files the first screen needs: settings.json (the
     * theme must be known before the first frame) and prompts.json (every sheet reads it). Both holders are `lazy`, so
     * when a screen asks first it simply waits for this same single load instead of starting a second one; when this
     * finishes first, the main thread never touches the disk for them at all.
     */
    fun warmUp() {
        appScope.launch {
            try {
                settingsStore.current // forces the lazy construction, which reads settings.json
                promptCatalog.config()
            } catch (e: Exception) {
                // A failed warm-up only means the first screen loads the file itself, with the usual error handling.
                Log.w("Startup", "Warm-up failed", e)
            }
        }
    }

    /** True for debug builds. Gates diagnostics (e.g. the Snip payload size line) so release builds log nothing extra. */
    val isDebuggable: Boolean get() = (appContext.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    val transport: HttpTransport by lazy { UrlConnectionTransport() }

    val keyRepository: KeyRepository by lazy { EncryptedFileKeyRepository(File(dir, "keys.enc"), KeystoreSecretCipher()) }
    val keyPools: KeyPoolRegistry by lazy { KeyPoolRegistry(keyRepository) }

    val profileRepository: ProfileRepository by lazy { FileProfileRepository(File(dir, "profiles.json")) }

    val promptCatalog: PromptCatalog by lazy { PromptCatalog(FilePromptsRepository(File(dir, "prompts.json"))) }

    val sessions: SessionRepository by lazy { FileSessionRepository(File(dir, "sessions.json")) }

    /** App preferences (theme, default response mode...). Reads settings.json once, on first access. */
    val settingsStore: SettingsStore by lazy { SettingsStore(FileSettingsRepository(File(dir, "settings.json"))) }

    val engine: AiEngine by lazy {
        AiEngine(
            profileRepository, keyPools, promptCatalog, transport,
            // Read at the start of every request, so the Settings switch takes effect immediately.
            streamingEnabled = { settingsStore.current.streamingEnabled },
        )
    }

    val historyRepository: HistoryRepository by lazy { FileHistoryRepository(File(dir, "history.json")) }

    /** Recorded Text Edit / Snip results and saved chats as one list. Blocking: use it off the main thread. */
    val history: HistoryService by lazy { HistoryService(historyRepository, sessions) }

    /**
     * What the Text Edit and Snip flows call when a result is ready. Writes on [appScope] (IO), so it never blocks the UI,
     * and checks the Settings switch each time it is asked to record.
     */
    val historyRecorder: HistoryRecorder by lazy {
        HistoryRecorder(
            service = history,
            isEnabled = { settingsStore.current.historyEnabled },
            scope = appScope,
            // The exception only: never the entry's text.
            onError = { Log.w("History", "Could not save a history entry", it) },
        )
    }
}
