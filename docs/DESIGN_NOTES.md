# Design notes (Design system and implementation)

The design system implementation is centralized in `app/src/main/kotlin/com/aipromptbridge/designsystem/` (`Color.kt`, `Type.kt`, `Shape.kt`, `Theme.kt`, `AipbIcons.kt`, `Components.kt`, `ListComponents.kt`, `Inputs.kt`, `Effects.kt`, `Circuit.kt`).

Direction: **"Signal Glass"** (replaces the earlier "copy editor's blue pencil" look). The reference was a dark, luminous "circuit theater": near-black canvas, glass panels, soft light, a hero that shows a system working. It is adapted rather than copied (no brand, copy, or layout of the reference is reused), and made warmer and more alive:

- **Six signal hues with a meaning** instead of one accent: violet = text edit / brand, cyan = snip, mint = chat / success, amber = keys / history / favorites, rose = destructive / errors, blue = system / connection. A row's icon chip, section dot and switch glow all take the hue of what the row is about.
- **Brand gradient** (violet `#6B3DF5` to blue `#4263F0`) on primary buttons, selected chips and the switch on-state. White labels on it (5.8:1 / 4.9:1).
- **Glass surfaces**: translucent fill lit from the top, hairline edge, brighter rim on the top edge. Never nested.
- **Aurora backdrop**: three slowly drifting colour blobs plus two faint vertical construction lines at the 16 dp margins, behind every screen.
- **A hero that tells the truth**: the Settings home shows `BridgeScene` (selection, snip, chat and history nodes wired to a central bridge module, with pulses travelling along the traces) above a status pill generated from the real connection state ("Ready · model · N keys", "Add an API key to get started"). Empty states use `GlowEmblem`.
- **Type**: Manrope headings, Inter body, both bundled variable fonts (SIL OFL 1.1; licences in `docs/fonts/`, about 400 KB total). Headings use a light-to-blue gradient with a faint glow (`AipbTitle`).
- **Light theme** ("daylight") keeps the same structure: lavender-white canvas, white glass, deeper hues (all of them 4.5:1 or better on the canvas).

Palette values live in `Color.kt` (`LightColors` / `DarkColors` for Material, `AipbExtraColors` for hues, glass, brand, aurora). `tools/contrast_audit.py` checks them, including text on glass over the strongest part of the aurora.

## Screen implementation status
The Signal Glass restyle was written in an environment without the Android SDK or Maven access, so **none of it has been compiled or run on a device yet**. Earlier "verified on device" statuses applied to the previous look.

| Feature area | Implemented in | Status |
|---|---|---|
| Text Edit (idle selection) | `feature/textedit/TextEditSheet.kt` (`SelectionPreview`, `ActionBar`) | restyled (Signal Glass), not yet compiled |
| Text Edit (loading & result) | `LoadingBlock`, `ResultBlock` (with read-only copy fallback) | restyled, not yet compiled |
| Chat mode (expanded conversation) | `feature/textedit/ChatViewModel.kt`, `TextEditSheet.kt` | restyled (tinted user bubble, mint-ruled replies), not yet compiled |
| Dark theme | `DarkColors` in `designsystem/Color.kt` | now the hero theme; contrast audit passes |
| Screen snip (region selector) | `feature/snip/RegionSelector.kt`, `SnipActivity.kt` | restyled (cyan frame, forced dark overlay), not yet compiled |
| Snip action sheet | `feature/snip/SnipSheet.kt` | restyled, not yet compiled |
| Settings & security | `feature/settings/SettingsScreen.kt`, `ProfilesScreen.kt`, `KeysScreen.kt` | restyled (hero, hued sections), not yet compiled |
| Actions & prompt editor | `feature/prompteditor/ActionsScreen.kt` | restyled, not yet compiled |
| Action editor | `feature/prompteditor/ActionEditScreen.kt` (custom icon picker, system prompt) | restyled, not yet compiled |
| Modifiers editor | `feature/prompteditor/ModifiersScreen.kt` | restyled, not yet compiled |
| History list | `feature/history/HistoryScreen.kt` | restyled (kind-hued rows, glow empty states), not yet compiled |
| History detail | `feature/history/HistoryDetailScreen.kt` (`HistoryDetailContent`) | Compose, built from the design system (was XML until the all-Compose change), not yet compiled |

## Specific non-standard elements omitted from implementation
- Fake mock status text ("Region #04", "Buffered", "Selection area: 68% of screen", "Jinja2 Ready", "Engine Ready", "ANDROID 14 IPC BINDER", "Tone Calibration" timestamp).
- Raw icon id shown as a text label (`auto_fix_high`): replaced with a real icon picker.
- Account avatar in app bars (the app does not use accounts).
- Generic AI sparkle icons in the composer: neutral or action-specific icons are used instead.
- The snip thumbnail displays the real cropped bitmap rather than a static placeholder illustration.
- Resolved layout wrapping bugs from mockups (profile chip labels and action button layouts fit single rows without awkward truncation).

## Completed design extensions
- Read-only selection result handling (primary action switches to "Copy" when the target text field is non-editable).
- Error state feedback (implemented via `ResultViews.kt` `ErrorPanel`).
- API keys management, connection profile CRUD, Quick Settings tile flow, and system screen capture consent handling.
- Snip "Continue in chat" transition (passes the cropped screenshot bitmap into a multi-turn chat session).

## Rules
Glass panels 16 dp, fields 14 dp, chips 12 dp, capsule buttons, 28 dp top corners on sheets and dialogs, 48 dp touch targets, type scale 24/20/16/14 in Manrope (headings) and Inter (body), monospace only for pixel sizes / model ids,
Material icons (no emoji — the original desktop app used emoji icons; they are mapped to icon ids by `tools/generate_default_prompts.py`),
no cards inside cards. Gradient, glow and blur are allowed only through the helpers in `Effects.kt` / `Circuit.kt`, and every hue keeps one meaning (table in `AGENTS.md`).
Motion respects the system animation setting (`rememberAmbientMotion()`).

## Mockup and README images
`docs/mockup/mock.html` is a hand-built HTML mockup of these screens; its CSS variables mirror `Color.kt`, `Shape.kt` and `Type.kt`. `docs/mockup/render.js` + `pack.py` turn it into the images in `docs/images/` used by the README. It is a picture of the intended design, not a capture of the app, so keep it in step with the tokens and replace the images with device screenshots when you have them.
Data-driven items (actions, modifiers, profiles, keys) get a stable hue from `AipbAccent.forKey`, which skips rose so that rose stays reserved for destructive / error states.
