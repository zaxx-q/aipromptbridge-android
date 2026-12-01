# Snip image pipeline: size, encoding, and why

What happens between "the user selected a region" and "bytes in the request", and the evidence behind each number.
The constants live in `core/.../snip/SnipImageSizing.kt`; change one only together with this document.

## What it does

1. The selected region is cropped from the full-screen capture.
2. If its longer side is above `MAX_LONG_EDGE_PX` it is shrunk to that, through steps that never shrink by more than
   `MAX_SINGLE_STEP_RATIO`. Smaller crops are never touched or enlarged.
3. It is encoded as PNG. Only if that PNG is above `PNG_BUDGET_BYTES` is it also encoded as JPEG (`JPEG_QUALITY`), and the
   smaller one is sent.
4. The sheet header says what really goes out, e.g. `706 × 1568 · PNG (from 1080 × 2400)`; the thumbnail is the prepared
   image, not the original crop. Debug builds log one line with sizes and byte counts (never pixels or text).

The decisions are `:core` code with unit tests (`SnipImageSizingTest`); `SnipImageEncoder` (`:app`) only carries them out.

## The constants

| Constant | Value | Reason (details below) |
|---|---|---|
| `MAX_LONG_EDGE_PX` | 1568 | Anthropic's documented downscale point for standard-tier models; about 2x above where measured legibility starts to fail; about 30% fewer PNG bytes than 2048 and 50% fewer than 2576 |
| `MAX_SINGLE_STEP_RATIO` | 2.5 | One-shot bilinear is clean up to 2x, slightly off at 3x, broken at 4x (measured) |
| `PNG_BUDGET_BYTES` | 768 KiB | 1.8x the largest text-only full-screen PNG measured (430 KB); photographic content measured 1.5 MB |
| `JPEG_QUALITY` | 90 | Conventional and conservative; the measurement could not rank qualities (see limits) |

## Provider facts used

Fetched 2026-11-29. Provider limits change; re-check before moving a constant.

- **Anthropic** ([vision docs](https://platform.claude.com/docs/build-with-claude/vision)): JPEG, PNG, GIF, WebP. Images over
  1,568 px on the long edge (standard tier: most models) or 2,576 px (high-resolution tier: Claude 4.7 and later) are downscaled before processing. Cost is
  `ceil(w/28) × ceil(h/28)` visual tokens. Maximum 8000 × 8000 px; 10 MB per image on the API, 5 MB on Amazon Bedrock (base64).
  "Heavy JPEG compression can make text difficult to read."
- **OpenAI** ([images guide](https://developers.openai.com/api/docs/guides/images-vision)): PNG, JPEG, WebP, non-animated GIF;
  large images are fitted into a bounded box before processing and are not upscaled.
- **Gemini** ([image understanding](https://ai.google.dev/gemini-api/docs/image-understanding)): PNG, JPEG, WebP, HEIC, HEIF;
  inline data is limited to 20 MB per request in total.

All three accept PNG and JPEG, which is why only those two are used. "OpenAI-compatible" profiles can point at local servers
whose WebP support is unknown.

## Measurement

`tools/snip-encoding/measure.py` renders phone-density screenshots with known text (Chromium; light and dark, serif and sans,
code, grey fine print, a table, a photo with caption, and full-screen pages with 14, 11 and 9 dp text), re-encodes them the way
`Bitmap.compress` can, and has Tesseract read them back. Legibility is the character error rate (CER) against the known text.
Raw rows: `tools/snip-encoding/results-2026-11-29.csv`. Re-run it before changing a constant.

### A. Encodings at native size (10 scenes, 1296 px wide, about 3x density)

| Format | Total KB | Worst CER |
|---|---|---|
| PNG | 3339 | 0.031 |
| WebP lossless | 1702 | 0.031 |
| JPEG q95 / q90 / q85 | 2841 / 2170 / 1834 | 0.061 |
| JPEG q80 / q70 / q50 / q30 | 1634 / 1382 / 1104 / 884 | 0.123 / 0.031 / 0.046 / 0.061 |
| WebP lossy q90 / q80 / q50 | 1109 / 829 / 627 | 0.123 / 0.031 / 0.046 |

Worst case in every row is the photo-with-caption scene, where a 65-character caption differs by 2 to 8 characters and the
ordering is not monotonic in quality (q70 scores better than q80): that is noise, not a ranking.

Per-scene bytes, text screens (PNG → JPEG q90 → WebP lossless): article 154 → 180 → 37 KB, chat (dark) 94 → 105 → 33 KB,
code 78 → 73 → 21 KB, table 74 → 88 → 19 KB. Photo with caption: 1546 → 167 → 1281 KB.

### B. Long-edge cap on a full-screen crop (source 1464 × 3120)

PNG bytes / CER, three text sizes (14 dp / 11 dp / 9 dp):

| Cap | Sent size | 14 dp | 11 dp | 9 dp |
|---|---|---|---|---|
| none | 1464 × 3120 | 380 KB / 0.00 | 483 KB / 0.00 | 476 KB / 0.00 |
| 2576 | 1209 × 2576 | 684 / 0.00 | 883 / 0.00 | 859 / 0.00 |
| 2048 | 961 × 2048 | 498 / 0.00 | 629 / 0.00 | 610 / 0.00 |
| **1568** | **736 × 1568** | **342 / 0.00** | **430 / 0.00** | **418 / 0.00** |
| 1280 | 601 × 1280 | 254 / 0.00 | 321 / 0.00 | 307 / 0.00 |
| 1024 | 480 × 1024 | 183 / 0.00 | 237 / 0.00 | 231 / 0.00 |
| 768 | 360 × 768 | 127 / 0.00 | 157 / 0.00 | 146 / 0.04 |
| 512 | 240 × 512 | 68 / 0.03 | 78 / 0.29 | 69 / 0.60 |
| 384 | 180 × 384 | 40 / 0.58 | 44 / 0.78 | 37 / 0.82 |

- Errors first appear at a 768 cap (9 dp text) and break at 512. A 1568 cap on a full-screen crop is a scale of about 0.5,
  roughly twice as far from the failure point as the measured floor (0.25 for 9 dp).
- Shrinking a PNG is not always a saving. Resampling adds anti-aliasing to flat areas: shrunk to 2576, the PNG is 80% larger
  than the unscaled one (684 vs 380 KB); it only drops below the original near the 1568 cap. The cap protects latency, provider
  token cost and photo-heavy content more than text-only crops. That is why crops within the cap are sent untouched.

### C. Resize method (lossless PNG, CER; 11 dp / 9 dp text)

| Shrink | Lanczos (reference) | One-shot bilinear (what Android's `createScaledBitmap` is assumed to do) | Stepped, as shipped |
|---|---|---|---|
| 2x | 0.000 / 0.000 | 0.000 / 0.000 | 0.000 / 0.000 |
| 3x | 0.000 / 0.001 | 0.004 / 0.017 | 0.001 / 0.002 |
| 4x | 0.002 / 0.035 | 0.049 / 0.395 | 0.002 / 0.054 |
| 5x | 0.048 / 0.262 | 0.605 / 0.720 | 0.318 / 0.704 |

Phone captures shrink by 1.5 to 2x (2400 or 3200 px to 1568) and tablets and 4K screens by 1.6 to 2.5x, so a single step is the
usual case. Stepping helps at 3x and 4x. At 5x it does not (a 7,840 px source for the default cap, bigger than any screen),
so very large selections are not covered by this evidence.

## Two ways this measurement fooled me, kept as warnings

1. **Tesseract's default (Otsu) binarisation** dropped a whole chat bubble for a *lossless* image at one scale and not at the
   next (CER 0.47 vs 0.00). The script uses Sauvola thresholding (`thresholding_method=2`); with it the same inputs are stable.
2. **A corpus that repeats one paragraph** made WebP lossless look 16x smaller than PNG, because WebP can match repeats over
   long distances and PNG's 32 KB window cannot. The corpus now uses non-repeating text, and the gap is 2 to 5x.

## What this does not tell you (unverified)

- **Tesseract is a proxy for a multimodal model.** Models are usually more tolerant of blur than Tesseract and about as
  sensitive to JPEG ringing, but this was not tested. Because the proxy could not separate JPEG q30 from q95 on clean text at
  this density, `JPEG_QUALITY = 90` rests on convention and Anthropic's warning, not on a measured optimum. JPEG is a fallback for
  photographic content, where it is hardest to see and cheapest, not the default for text.
- **Encoders:** PIL uses libjpeg-turbo and libwebp, as Android does, but Android's chroma subsampling for `Bitmap.compress(JPEG)`
  is not documented; 4:2:0 (the worse case for coloured text) was measured.
- **Time on a phone** was not measured: PNG compression of a 1568 px crop, the extra JPEG encode, and the resize.
- **`Bitmap.createScaledBitmap` / `Canvas.drawBitmap` with `FILTER_BITMAP_FLAG`** is assumed to be bilinear without pre-filtering.
  If a device does pre-filter, the stepping is harmless.
- **WebP lossless** was left out although it is 2 to 5x smaller than PNG on text (and about the same on photos): `Bitmap.compress`
  with `WEBP_LOSSLESS` timing is unknown, and local OpenAI-compatible servers may not decode WebP. See "To check next".
- **Real screenshots and real models** were not used. Nothing here shows how an actual Claude, GPT or Gemini request answers
  at 1568 vs 2048 px.

## To check next (needs a phone and keys)

1. Time `SnipImageEncoder.encode` for a full-screen selection and for a photo-heavy one on a mid-range device.
2. Send 10 to 20 real screenshots (small text, tables, code) to each provider at caps of 1568, 2048 and 2576; compare answers.
   Raise `MAX_LONG_EDGE_PX` if detail is lost; Claude 4.7 and later read up to 2,576 px.
3. If PNG sizes or time hurt, try `WEBP_LOSSLESS` (min SDK is 30, so it exists) and a profile-level opt-in for it.
4. Confirm on a device that a full-screen Snip logs a payload of roughly 350 to 450 KB for text-heavy screens (debug build,
   tag `SnipPayload`).
