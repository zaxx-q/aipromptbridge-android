# Changelog

All notable changes to this project will be documented in this file.
The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Changed

- **Full visual redesign, "Signal Glass".** The app's look was rebuilt from a flat, single-accent system into a luminous dark theme (with a matching light variant): glass panels over a slow aurora backdrop, a violet-to-blue brand gradient for primary actions, and six signal hues with fixed meanings (violet = text edit, cyan = snip, mint = chat/success, amber = keys/history/favorites, rose = destructive/errors, blue = system). Every screen, dialog and sheet was restyled; behaviour, state and `:core` are unchanged.
- **New Settings hero**: an animated bridge schematic (selection, snip, chat and history nodes wired to a central module) above a status pill built from the real connection state ("Ready · model · N keys", "Add an API key to get started").
- **Typography**: bundled Manrope (headings) and Inter (body) variable fonts, about 400 KB; the monospace face is unchanged. Licences are in `docs/fonts/`.
- **History detail (XML)** restyled with plain platform resources only (glass drawables, theme attributes, per-kind hues); the Activity is untouched.
- **New launcher icon** (night-circuit background, gradient bridge glyph, themed-icon silhouette) and a window background that matches the theme.
- Region selector uses a fixed dark overlay with a cyan frame, rule-of-thirds lattice and glass readouts.
- `tools/contrast_audit.py` now also checks text on glass over the strongest aurora, the brand gradient, every signal hue, and tinted chips (all pass); the dark `outline` colour was lightened to `#7B84A0` for that reason.
- Docs: `AGENTS.md` design rules (previously "no gradients, glow or blur, one cobalt accent, Roboto") and `docs/DESIGN_NOTES.md` rewritten for the new system. The earlier rules were changed on purpose, at the project owner's request.

### Not yet verified

- This redesign was written in an environment without the Android SDK or access to Maven, so it has **not been compiled, unit-tested or run on a device**. Syntax was checked with a Kotlin parser and imports/symbols with a script, but run `./gradlew clean :core:test :app:assembleDebug` and walk through each screen (light and dark, system animations on and off) before releasing.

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
