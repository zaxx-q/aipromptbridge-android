# Developer Guide & Technical Notes

This document contains architectural decisions, implementation history, verification procedures, and developer notes for **AIPromptBridge for Android**.

---

## 1. Architecture Overview

The project is structured into two Gradle modules to ensure clean boundaries and rapid JVM unit testing:

```
core/   (pure Kotlin/JVM — NO android.* imports)              app/   (Android: Compose UI + OS integration)
  http/      HttpTransport interface (fakeable)                 AipbApp, AppContainer (manual DI, lazy singletons)
  model/     ChatMessage, Role, ContentPart (sealed)            data/        UrlConnectionTransport, KeystoreSecretCipher
  provider/  AiProvider (ABSTRACT, template-method retry)       designsystem/ Color/Type/Shape/Theme, AipbIcons, Components
             GeminiProvider, OpenAiCompatibleProvider,          feature/textedit/  ProcessTextActivity, TextEditSheet, ViewModel
             AnthropicProvider, ProviderRegistry                feature/snip/      Tile, CaptureService, SnipActivity, selector, sheet
  keys/      KeyPool (rotation), KeyRepository, KeyPoolRegistry feature/settings/  Settings, Profiles, Keys screens
  profile/   ConnectionProfile, ProfileResolver                 feature/prompteditor/ Actions, ActionEdit, Modifiers screens
  prompt/    PromptAction/Group/Modifier/Config, PromptComposer,feature/common/    ErrorPanel, clipboard/share helpers
             PromptMerge, PromptCatalog, DefaultPrompts(+Data)  nav/         Screen, Destination, NavViewModel
  session/   ChatSession, SessionRepository                     feature/history/ History list (Compose), detail ViewModel + Parcelable
  history/   HistoryItem (sealed), HistoryService/Organizer/    feature/history/xml/ the ONE XML screen (see section 6)
             Recorder/Repository, retention caps                tools/       AiTool + ToolRegistry
  diff/      WordDiff (LCS word diff for the result view)
  snip/      CropMath (view -> bitmap pixel mapping)
  storage/   File*Repository, EncryptedFileKeyRepository
  engine/    AiEngine  <— the ONLY entry point features call
  tool/      ToolId (Text Edit, Snip)
```

### Request Flow (Text Edit)
1. `ProcessTextActivity` receives `android.intent.action.PROCESS_TEXT`.
2. `TextEditViewModel.run(action)` calls `AiEngine.runAction(ToolId.TEXT_EDIT, PromptRequest)`.
3. `PromptComposer.compose` builds the message payload (system instruction + active modifiers + action task + output rules + `<text_to_process>`).
4. `ProfileResolver.resolve` determines the connection profile (action override → tool setting → global active profile → built-in fallback).
5. `ProviderRegistry.create` instantiates the corresponding `AiProvider`.
6. `AiProvider.generate` runs the request loop with automatic key rotation and retry delays on rate limits.
7. `GenerateResult` returns to `TextEditViewModel`, which computes the LCS word diff using `WordDiff`.
8. `TextEditSheet` renders the diff with additions highlighted and deletions struck.

### Dependency Rules
- `:core` depends on nothing Android. All persistence uses `java.io.File` and is testable on the desktop JVM.
- `:app` depends on `:core`. Features talk to AI models **only** through `AiEngine`, never directly to providers or HTTP transports.

---

## 2. Key Technical Decisions & Rationale

| Decision | Rationale |
|---|---|
| **Two Gradle modules** (`:core` pure JVM + `:app`) | Fast JVM unit tests for all domain and data logic without emulator overhead. |
| **Jetpack Compose + Material 3** | Declarative UI matching the Stitch design system tokens directly. |
| **Text trigger = `ACTION_PROCESS_TEXT`** | Native Android text selection integration; requires zero special background permissions and supports in-place replacement. |
| **Snip trigger = Quick Settings Tile → Single Activity** | Starts `SnipActivity` in the foreground to conform with Android 14+ background launch restrictions; handles system consent, frame capture, region crop, and action sheet in a single flow. |
| **Template-method `AiProvider`** | Retries and key pool rotation live once in `AiProvider.generate`; provider subclasses only format request JSON and parse response JSON. Coroutine cancellation aborts the active HTTP request cleanly. |
| **`HttpTransport` interface + `HttpURLConnection`** | Pure JVM implementation with zero external HTTP dependencies; easily faked in unit tests. |
| **AES-GCM Keystore Encryption** | API keys are stored encrypted on-device via Android Keystore authenticated encryption (`EncryptedFileKeyRepository`). |
| **Deterministic Prompt Generation** | Default prompts (~65 KB of prompt engineering, including Humanizer and Code Review) are mechanically generated from the desktop app via `tools/generate_default_prompts.py`. Never hand-edit `DefaultPromptsData.kt`. |
| **3-Way Prompt Merge (`PromptMerge`)** | Preserves user customizations while allowing app updates to ship improved default prompts. Default actions edited by the user are marked `isDefault = false`. |
| **History stores text only, with caps** | Results are kept as text (never screenshots) so the file stays small and nothing sensitive is captured by accident. Caps (200 entries, 10,000 characters per text) bound `history.json` to a few MB; favorites are spared first. |
| **History logic in `:core`, UI thin** | Search, filters, day grouping and retention are pure functions or small classes with an injectable clock and zone, so they are unit tested on the JVM. Screens only draw state from a ViewModel. |
| **One XML screen, on purpose** | The History detail screen is XML + View Binding to satisfy a course checklist. It is isolated in one package and a few `history_detail_*` resources, with all logic in a ViewModel a Composable can reuse unchanged (section 6). |

---

## 3. Implementation History & Milestones

- **Phase 0 (Compile & Core Verification):** Resolved compiler issues across Compose 1.12.0 / `compileSdk = 37`, MediaProjection nullability guards, and KDoc comment syntax. Fixed `WordDiff` equal whitespace tokens sliding in LCS.
- **Phase 1 (Text Edit):** In-place text processing with word diff rendering, copy/replace actions, and read-only field handling.
- **Phase 2 (Design System):** Stitch editorial design tokens (color schemes, control corner radii, typography, custom icons, dark & light themes).
- **Phase 3 & 5 (Settings, Profiles, Multi-key):** Connection profiles CRUD, multiple API keys per provider with rotation, triggers management, and theme settings.
- **Phase 4 (Chat Mode):** Multi-turn chat seeded with selection context, collapsible text preview pill, and inline replacement.
- **Phase 6 (Prompt Editor):** In-app prompt catalog management: action list, reorderable bar order (accessible up/down controls), group assignments, system prompt and task editors.
- **Phase 7 (Snip & Ask):** MediaProjection foreground service capture, zero-flicker frame grab, interactive touch crop with live dimensions, action sheet with cropped preview, and "Continue in chat" image context passing. Verified on Android 15 (API 35).
- **Phase 8 (Prompt Modifiers):** Real-time modifiers (Shorter, Formal, Variations, Language) injected dynamically into requests from the sheet tune toggle or dedicated editor.
- **Phase 9 (History):** Unified history of Text Edit / Snip results and saved chats (section 3a), a Compose list screen, and an XML detail screen (section 6).

### 3a. History design

- **Sources.** `HistoryService.items()` merges two stores into one list of `HistoryItem`: recorded action results (`HistoryRepository`, `history.json`) and saved chat sessions (`SessionRepository`). Item ids are `record:<n>` / `chat:<n>`, so the two number spaces never collide. Favorite flags for both live in `history.json` because the session store has no such field.
- **Hierarchy.** `HistoryItem` is a sealed class; `TextEditItem`, `SnipItem` (through `ActionResultItem`) and `ChatItem` override `input`, `output`, `title`, `id` and `searchText`. The screens use only the base type.
- **Recording.** `TextEditViewModel` / `SnipViewModel` call `HistoryRecorder.recordTextEdit/recordSnip` once when a result arrives. The recorder is created in `AppContainer`, reads the **Save history** switch at the moment of recording, and writes on `Dispatchers.IO` (never the main thread). A failed write is logged and dropped; it never breaks the action.
- **Caps.** `HistoryPolicy` (200 entries, 10,000 characters per text) is applied inside `HistoryRepository.add` in one atomic step. Favorites are spared first, the entry just added is never evicted by its own insertion, and "newest" means highest id (not timestamp), so a device clock that jumps back cannot drop fresh entries. Chats are not capped by History: they belong to the chat feature.
- **Grouping.** `HistoryOrganizer.groupByDay(items, now, zone)` is a pure function; `HistoryService` supplies `now` from an injected `Clock` and the zone from an injected function, so tests pin both.
- **Change notification.** `HistoryService.changes` is a `StateFlow<Long>` revision counter. The list and detail ViewModels re-read when it ticks, so a favorite toggled on one screen appears on the other.
- **Clear.** `HistoryService.clear()` removes records, favorites **and saved chat sessions** (the list shows chats, so clearing must remove them too). Turning the switch off does not delete anything and does not stop chats from being saved by the chat feature.

---

## 4. Verification Checklist

To verify the codebase:

```bash
# 1. Run all core JVM unit tests (244 tests)
./gradlew :core:test

# 2. Build debug and release APKs
./gradlew :app:assembleDebug :app:assembleRelease

# 3. Clean full build
./gradlew clean :core:test :app:assembleDebug :app:assembleRelease
```

Key verifications:
- **Core logic**: Retry/rotation virtual timing, request serialization for Gemini/OpenAI/Anthropic, prompt composition, word diff input reconstruction, JSON serialization round-trips, key masking, and chat history.
- **Keys at rest**: Run `adb shell run-as com.aipromptbridge cat files/keys.enc` (encrypted ciphertext only, no plaintext keys).
- **Prompt generator**: `python3 tools/generate_default_prompts.py && git diff --stat` produces zero diff.

### Release APK Signing
By default, release builds (`./gradlew :app:assembleRelease`) automatically sign APKs:
- **Production release keys**: Supply signing credentials via `keystore.properties` in the project root or environment variables (`KEYSTORE_FILE`/`KEYSTORE_PATH`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`). In GitHub Actions, configure secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD`.
- **Fallback**: If no custom release keystore is provided, Gradle signs the release APK using the standard debug keystore. This guarantees that all release artifacts are validly signed and installable on Android devices without `INSTALL_FAILED_NO_CERTIFICATES`.

### Automated Versioning & Releases
Releases are automated via Conventional Commits and Git tags (patterned after `arCade`):
- `tools/next_version.sh` inspects commits since the previous release tag:
  - `feat!:` or `BREAKING CHANGE:` → major bump
  - `feat:` → minor bump
  - others (`fix:`, `chore:`, `docs:`) → patch bump
  - `[skip release]` → skips release
- Computes `versionCode` monotonically from commit count (`git rev-list --count HEAD`).
- CI passes `VERSION_NAME` and `VERSION_CODE` into `./gradlew :app:assembleRelease`.
- Releases automatically use curated `CHANGELOG.md` sections when available, or generate notes directly from Conventional Commits.
- Preview next version locally: `bash tools/next_version.sh` (tests: `bash tools/tests/test_next_version.sh`).

---

## 5. Future Work / Stretch Enhancements

The following stretch enhancements are parked for future releases:

1. **Interactive Selection Handles** (`feature/snip/RegionSelector.kt`): Add corner and edge touch handles to resize the crop box after the initial drag gesture.
2. **Downscale Large Snip Crops** (`feature/snip/SnipViewModel.kt`): Automatically downscale high-resolution crops before Base64 encoding to optimize memory and API latency.
3. **Rich Markdown Rendering** (`feature/snip/SnipSheet.kt`): Render formatted Markdown for Snip action responses instead of plain text.
4. **Monospace Font File** (`designsystem/Type.kt`): Manrope and Inter are bundled as variable fonts in `res/font/`; the monospace face (pixel sizes, model ids) still uses the system monospace. Bundle a mono family such as JetBrains Mono if you want it to match on every device.
5. **Streaming Responses (SSE)** (`data/UrlConnectionTransport.kt`): Add Server-Sent Events parsing to `HttpTransport` for token-by-token real-time streaming in Chat mode.
6. **Provider Parameter Updates**: Support newer OpenAI `max_completion_tokens` parameter and Gemini `thinkingConfig`.
7. **Biometric Gate** (`data/KeystoreSecretCipher.kt`): Option to enforce biometric authentication (`setUserAuthenticationRequired(true)`) before decrypting stored API keys.
8. **Resume a chat from History**: History already lists and searches saved chats; opening one shows its first question and latest answer, but there is no way yet to continue the conversation from there.
9. **Detail screen in Compose**: Replace the XML detail screen with a Composable (section 6).

---

## 6. XML screen -> Compose migration checklist

The History detail screen (`HistoryDetailActivity`) is the **only** XML screen. It exists to satisfy a course checklist (XML views, View Binding, Intent + Parcelable between Activities); the rest of the app is Compose. It was built so that removing it is a short, mechanical job.

**Why it is easy to remove.** The Activity only inflates the layout, attaches listeners and draws `HistoryDetailUiState`. All state and logic is in `HistoryDetailViewModel` (`StateFlow<HistoryDetailUiState>` + `effects` + event functions `onFavoriteChanged`, `onCopyClicked`, `onShareClicked`, `onDeleteClicked/Confirmed/Dismissed`).

**Delete (everything XML-related):**

- [ ] The package `app/src/main/kotlin/com/aipromptbridge/feature/history/xml/` (only `HistoryDetailActivity.kt`).
- [ ] `app/src/main/res/layout/history_detail_activity.xml`.
- [ ] `app/src/main/res/drawable/history_detail_*.xml` (icons, panel, button backgrounds, favorite selector).
- [ ] `app/src/main/res/values/history_detail_{attrs,colors,strings,styles,themes}.xml` and `values-night/history_detail_themes.xml`.
- [ ] The `HistoryDetailActivity` `<activity>` block in `AndroidManifest.xml`.
- [ ] `viewBinding = true` (and its comment) in `app/build.gradle.kts`.

**Keep (still valid after the migration):** `HistoryDetailArgs` (Parcelable), `HistoryDetailViewModel` with its factory, state and effects, `HistoryLabels.kt`, and everything in `:core`. If the new detail screen is not an Activity of its own (for example a state inside `HistoryActivity`), `HistoryDetailArgs` and the Parcelize plugin in `build.gradle.kts` / `libs.versions.toml` may go too.

**Write:**

- [ ] `feature/history/HistoryDetailScreen.kt`: a stateless `HistoryDetailContent(state: HistoryDetailUiState, onBack, onFavoriteChanged, onCopy, onShare, onDelete, onDeleteConfirmed, onDeleteDismissed)` built from the design system (`AipbTopBar`, `SectionHeader`, `Panel`, `PrimaryButton`, `SecondaryButton`, `ConfirmDialog`, `AipbIcons.Star` / `StarFilled`). Show `ConfirmDialog` while `state.confirmingDelete` is true.
- [ ] A Compose `HistoryDetailActivity` (same name, in `feature/history/`): `by viewModels { HistoryDetailViewModelFactory(container, HistoryDetailArgs.from(intent)!!) }`, `setContent { AipbAppTheme(container.settingsStore) { ... } }` (this replaces the explicit Light/Dark theme switch the XML Activity does), and a `LaunchedEffect` collecting `viewModel.effects` with the same mapping the XML Activity has in `perform()`: `Copy` -> `copyToClipboard`, `Share` -> `shareText`, `Close` -> `finish()`, `Gone` -> toast + `finish()`.
- [ ] A manifest entry for it (no theme override needed: the application theme applies).
- [ ] In `HistoryActivity.openDetail()` change the import from `...history.xml.HistoryDetailActivity` to the new class. It is the only line in the list that knows the detail screen is XML.
- [ ] Update `docs/PEMETAAN_MATERI.md` (items 5, 6 and 10 no longer have an XML screen) and the CHANGELOG.

**Check:** `./gradlew :app:assembleDebug`, then search for `databinding`, `history_detail_` and `R.layout` (nothing should remain), and open History -> an entry on a device to confirm favorite, copy, share and delete still work.
