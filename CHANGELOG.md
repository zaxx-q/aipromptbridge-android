# Changelog

All notable changes to this project will be documented in this file.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [1.2.1] - 2026-12-1

### Changed

- **The whole app is Jetpack Compose now: no XML UI is left.** The History entry screen was the last XML + View Binding screen. It is now `HistoryDetailScreen.kt` (a stateless `HistoryDetailContent`, built from the design system: `AipbTopBar`, `IconChip`, `ChoiceChip`, `SectionHeader`, `Panel`, `PrimaryButton`, `SecondaryButton`, `ConfirmDialog`) plus a Compose `HistoryDetailActivity` in `feature/history/` (the XML one in `feature/history/xml/` is gone). `HistoryDetailViewModel` and `HistoryDetailArgs` did not change, so the behaviour is the same: Favorite, Copy, Share, Delete with confirmation, the whole conversation of a chat, **Continue chat**, and the refresh when the chat sheet closes.
- **Look of the History entry.** It is drawn with the same components as the rest of the app, so it differs a little from the XML version: the Favorite toggle is the amber `ChoiceChip` used for "Favorites" in the list (it fixes the star touching the pill's edge for good, because a chip has no `CheckBox` button), message and Input / Output panels are glass `Panel`s tinted by role, and **one** button is filled: "Continue chat" on a chat, "Copy" on every other entry (a chat used to show two filled buttons). Text in the panels can still be selected with a long press. The entry follows the in-app Light / Dark choice through `AipbTheme`, like the other screens.
- The status and navigation bar icon colours for a forced Light / Dark choice are set by one shared `Activity.applySystemBarIcons` (`feature/common/SystemBars.kt`) instead of a copy in each Activity.
- The "Delete this entry?" texts are shared by the list and the detail screen (`HistoryLabels.kt`).

### Removed

- All XML UI: `res/layout/` (both layouts), the 22 `history_detail_*` drawables and the right-to-left copy, `values/history_detail_*` (attrs, colors, strings, styles, themes) and `values-night/history_detail_themes.xml`, the `Theme.Aipb.HistoryDetail` theme and the manifest theme override, `viewBinding = true` in `app/build.gradle.kts`. What remains is only what Android requires: the manifest, the window themes and window background colours, `strings.xml`, the launcher and tile icons, and the fonts (also used by Compose).
- The "XML screen -> Compose migration checklist" (`docs/DEVELOPMENT.md`, section 6): done.
- `docs/PEMETAAN_MATERI.md`: the course-checklist items that needed XML (XML views, XML ViewGroup, View Binding, XML listeners) have no code behind them any more and are marked as such. The Activity + Intent + Parcelable items still hold.

## [1.2.0] - 2026-12-1

### Added

- **Continue chat from History.** A chat entry now has a **Continue chat** button that reopens the chat bottom sheet with the whole saved conversation, so the chat can go on; new messages are saved to the same entry. The sheet has the profile chip (it starts on the profile the chat was saved with) and Close, and it is the same chat as in Text Edit and Snip (streaming, Stop, Retry, the guard on closing with unsent text). It is a new, **non-exported** `ChatResumeActivity`, so no other app can open a saved chat. Replace is not offered (the app the text came from is gone). A resumed **Snip** chat is text only: the screenshot is never stored, and the sheet says so.
- A chat now saves what it needs to be continued: `ChatSession.context` (new, optional, so existing `sessions.json` files still load) holds the first message as the model saw it (task marker, selected text, what was typed) and the selected text. Without it a continued chat would have lost the text it is about after the first follow-up. Chats saved before this version are continued without it, and the sheet says so. `ChatItem` gained `messages`, `sessionId` and `transcript`; `ChatSession` gained `tool`; new `ChatTranscript`.
- **Profile picker in the Snip sheet**, the same chip and menu as in Text Edit, shown under the header in both the result and the chat view. The choice applies to that snip only: it is used by every action, by Retry and by the chat that continues a result, it is forgotten when the flow ends, and it is locked while a request is running. A chat that continues a Snip result records the chosen profile on its saved session from the moment it is created (`ChatViewModel` takes an optional `initialProfileOverride`).

### Changed

- **Text Edit says why there is no Replace button.** When the app the text was selected in marks it read-only (`EXTRA_PROCESS_TEXT_READONLY`), an edit result and the chat now show a short line saying so, instead of the button just being missing.
- **History: Copy and Share on a chat send the whole conversation** (You / Assistant, in order), not only the last answer.

### Fixed

- **History showed only the first question and the last answer of a chat.** The whole conversation was always saved (every turn is written to the session); the History entry only displayed `input` (first message) and `output` (last answer). The entry now lists every message, oldest first, and searching already looked through all of them.
- **Faint horizontal line across the screen while a bottom sheet was open.** `Modifier.border` was passed as the `modifier` of `ModalBottomSheet`, and Material applies that modifier *before* it moves the sheet into place, so the border was drawn on an un-moved copy of the sheet's rectangle at the top of the screen. The bottom edge of that copy was the line, at y = the sheet's height (beside the handle for a half-height sheet, elsewhere for others); its rounded top corners showed in the status bar area. The rim is now drawn inside the sheet's own column.
- **Thick band around the bottom-sheet drag handle** (Snip and Text Edit). Material's handle sat in its own 48 dp strip above the content, outside the aurora, so it read as a thick dark border with a hard edge. The handle is now the first child of the sheet's column (same size and colour, 32 dp strip), the aurora and the rim run unbroken behind it, and screen readers keep a "Close" action on it that goes through the dismiss guard.
- **History entry: the Favorite star touched the left edge of its pill.** A `CheckBox` draws its button at the very edge of the view and ignores `paddingStart` (padding only moves the label). The room around the star is now part of the button drawable (`history_detail_favorite_button`, with a right-to-left copy).

## [1.0.0] - 2026-12-1

### Added

- **Streaming responses** for Gemini, OpenAI-compatible providers and Anthropic: answers appear as they are written in Text Edit, Snip and Chat. **Stop** keeps the text that arrived (shown as *incomplete*; in chat it stays as the assistant message). Retry and key rotation happen only before the first text. New Settings switch **Stream responses** and a per-profile switch (both default on). See `docs/STREAMING.md`.
- **Profile picker** next to the active profile in the Text Edit sheet (applies to that sheet only).
- **Guarded bottom sheet**: swipe, tap outside and Back ask first while a request runs or typed text is unsent.
- **Snip crop handles**: after drawing the rectangle, drag a corner or edge to resize it and the inside to move it.
- **Snip images are downscaled** (long edge at most 1568 px, PNG budget, then JPEG) and the preview label states what is sent. A debug-only log line reports sizes and timings (never image data). See `docs/SNIP_IMAGE_PIPELINE.md`.
- **Markdown in Snip results and Snip chat** (headings, lists, bold/italic/code, links, fenced code), without a new dependency. Copy and Share use the original text.
- **Plain-language errors**: wrong key, rate limit, used-up quota, no connection, timeout, overloaded provider and more, with the provider's own text as a detail line.
- `:core`: `HttpTransport.stream` + `HttpStreamEvent`, `SseParser`, stream decoders, `InlineThinkingFilter`, `FailureMessages`, `NetworkProblem`, `MarkdownLite`, `SelectionEdit`, `SnipImageSizing`, `OneShotHandoff`, `ProfilePicker`, `SheetDismissPolicy`. About 197 new unit tests (441 in total) and 12 ViewModel tests in `:app`.
- `docs/STREAMING.md`, `docs/SNIP_IMAGE_PIPELINE.md`, `tools/snip-encoding/` (measurement script and results).

### Changed

- **Full visual redesign, "Signal Glass".** The app's look was rebuilt from a flat, single-accent system into a luminous dark theme (with a matching light variant): glass panels over a slow aurora backdrop, a violet-to-blue brand gradient for primary actions, and six signal hues with fixed meanings (violet = text edit, cyan = snip, mint = chat/success, amber = keys/history/favorites, rose = destructive/errors, blue = system). Every screen, dialog and sheet was restyled; the redesign itself changed no behaviour, state or `:core` code.
- **New Settings hero**: an animated bridge schematic (selection, snip, chat and history nodes wired to a central module) above a status pill built from the real connection state ("Ready · model · N keys", "Add an API key to get started").
- **Typography**: bundled Manrope (headings) and Inter (body) variable fonts, about 400 KB; the monospace face is unchanged. Licences are in `docs/fonts/`.
- **History detail (XML)** restyled with plain platform resources only (glass drawables, theme attributes, per-kind hues); the Activity is untouched.
- **New launcher icon** (night-circuit background, gradient bridge glyph, themed-icon silhouette) and a window background that matches the theme.
- `AipbAccent.forKey` (the stable hue given to actions, modifiers, profiles and keys) no longer hands out rose, so rose keeps meaning "destructive / error". Items that had rose get another hue.
- Region selector uses a fixed dark overlay with a cyan frame, rule-of-thirds lattice and glass readouts.
- `tools/contrast_audit.py` now also checks text on glass over the strongest aurora, the brand gradient, every signal hue, and tinted chips (all pass); the dark `outline` colour was lightened to `#7B84A0` for that reason.
- Docs: `AGENTS.md` design rules (previously "no gradients, glow or blur, one cobalt accent, Roboto") and `docs/DESIGN_NOTES.md` rewritten for the new system. The earlier rules were changed on purpose, at the project owner's request.
- **Streaming is on by default.** `ConnectionProfile.streaming` is now stored as `stream` (default `true`). The old reserved `streaming` key was always `false` and is ignored, so existing profiles start streaming. Turn it off per profile or in Settings.
- Storage repositories write only when something changed (and once on first run); start-up reading and parsing no longer happen on the main thread.
- The full-screen screenshot is released when the Snip flow ends or is cancelled.
- Snip: the *Retry* button on an error now repeats the same action (it used to go back to the capture step).
- `:app` gains the test dependency `kotlinx-coroutines-test` (already in the version catalog and used by `:core`).
- Docs: README, DEVELOPMENT.md and AGENTS.md updated (test counts, streaming, removed finished items from the future-work list).

### Removed

- Unused `toolTitle()` in `feature/prompteditor/EditorSnapshot.kt`.


## [0.2.0] - 2026-11-29

### Added

- **History**: Finished Text Edit and Snip & Ask results are saved as text (never screenshots) and listed with the already-saved chat sessions in one place. Search, filters (All / Text / Snip / Chats), a Favorites filter, grouping by day (Today / Yesterday / Earlier), per-entry delete and **Clear history**.
- **History list screen** (Compose, own Activity) opened from Settings, and **History detail screen** (XML + View Binding, own Activity) opened with an explicit Intent that carries a `@Parcelize` argument. The detail screen shows input, output, tool and date, with Copy, Share, Delete and a Favorite checkbox.
- **Settings**: a *History* section with a **Save history** switch (default on), **Open history** and **Clear history**.
- `:core` `history` package: `HistoryItem` hierarchy (`TextEditItem`, `SnipItem`, `ChatItem`), `HistoryOrganizer`, `HistoryService` (injectable clock and time zone), `HistoryRecorder` (writes off the main thread), `HistoryRepository` (in-memory and file-backed) with retention caps (200 entries, 10,000 characters per text; favorites are spared first). 92 new unit tests.
- `docs/DEVELOPMENT.md`: History architecture and an "XML screen -> Compose migration" checklist.
- `docs/PEMETAAN_MATERI.md` (Indonesian): maps each study-club checklist item to files and classes.

### Changed

- `AppSettings.historyEnabled` (default `true`) and `SessionRepository.deleteAll()` (default method) were added to `:core`; both are additive and existing callers are unaffected.
- `TextEditViewModel` and `SnipViewModel` receive a `HistoryRecorder` and call it once when a result arrives. Nothing else in those flows changed.
- Build: applied the Kotlin Parcelize compiler plugin and enabled View Binding for the single XML screen. No new runtime dependencies.
- Docs: corrected stale version numbers (Kotlin 2.4.21, Compose BOM 2026.09.00, Gradle 9.8.2) and test counts.

## [0.1.1] - 2026-10-25

### Performance

- **APK Size Reduction (R8 Shrinking)**: Enabled R8 minification and resource shrinking for release builds, reducing the release APK size from ~45 MB to ~2.9 MB (~93.5% reduction) by stripping unused classes from `material-icons-extended` and unused Compose/Kotlin runtime code.
- **R8 ProGuard Rules**: Added rules preserving Kotlin Serialization reflection metadata for `@Serializable` entities.

## [0.1.0] - 2026-10-25

### Initial Release

- **System Text Processing**: Native Android `ACTION_PROCESS_TEXT` integration opening a bottom sheet to run prompt actions on selected text in any app.
- **Screen Snip & Vision**: Quick Settings tile capture workflow with interactive cropping for OCR, visual question answering, and image analysis.
- **Multi-Provider AI Engine**: Built-in support for Google Gemini, OpenAI, and Anthropic Claude APIs with key rotation on rate limits and errors.
- **Prompt Catalog & Customization**: Customizable actions and modifiers with 3-way merge on app updates.
- **Encrypted Local Storage**: Encrypted API key storage backed by Android Keystore (AES-GCM).
- **Design System**: Material 3 UI with WCAG-audited contrast ratios, dark and light mode support.
- **Automated CI/CD**: GitHub Actions workflow for building and publishing signed release APKs.
