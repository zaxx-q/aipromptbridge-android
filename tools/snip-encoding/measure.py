#!/usr/bin/env python3
"""Measures how Snip crop encodings trade payload size against legibility of text.

Why this exists: `SnipImageSizing` (core) picks the upload encoding and the maximum edge length. The numbers in it must
come from a measurement, not from taste. This script renders phone-density "screenshots" with KNOWN text (Chromium via
Playwright), re-encodes them the way Android's `Bitmap.compress` can (PNG, JPEG, lossy/lossless WebP) at several scales,
and asks Tesseract to read them back. Character error rate (CER) against the known text is the legibility score.

Run (any Linux box with Chromium for Playwright, tesseract, and `pip install pillow numpy rapidfuzz pytesseract playwright`):

    python3 tools/snip-encoding/measure.py --out /tmp/snip-measure          # writes results.csv + summary.md

Read the limits before trusting a number (they are repeated in docs/SNIP_IMAGE_PIPELINE.md):
  * Tesseract is a proxy. A multimodal model reads small or compressed text differently; it is usually MORE tolerant of
    blur than Tesseract and about as sensitive to JPEG ringing. A model-side check is the right next step (see the doc).
  * Variants are brought back to the original pixel size before OCR so that Tesseract's own preference for large glyphs
    does not drown the information loss we want to see. The result is "what survived", not "what Tesseract likes".
  * PIL's encoders (libjpeg-turbo, libwebp) are the same libraries Android uses, but Android's chroma subsampling choice
    for `Bitmap.compress(JPEG)` is not documented; 4:2:0 is measured here as the conservative (worse for coloured text) case.
  * Encode TIME on a phone is not measured here at all.
"""
from __future__ import annotations

import argparse
import csv
import io
import json
import random
import statistics
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path

import numpy as np
import pytesseract
from PIL import Image
from playwright.sync_api import sync_playwright
from rapidfuzz.distance import Levenshtein

DSF = 3  # 411 dp wide phones are 1080 px (2.625x) to 1440 px (3.5x) wide; 3x is the middle of that range.

LOREM = (
    "The committee reviewed the quarterly figures and agreed that delivery times had improved, although the cost of "
    "shipping to remote regions remained higher than forecast. Maria suggested a pilot with two carriers before the "
    "contract renewal on 14 March; Daniel asked for the raw numbers (1,284 parcels, 3.7% damaged) to be attached. "
    "Nobody objected, so the action items below were assigned and the meeting closed at 16:45."
)
CODE = '''fun backoff(attempt: Int, base: Long = 500L): Long {
    val capped = minOf(attempt, 6)
    val jitter = (0..250).random()
    return (base shl capped) + jitter   // ms
}
val retries = listOf(0, 1, 2, 3).map { backoff(it) }
println("delays=$retries total=${retries.sum()}")'''
CHAT = [
    ("Can you send me the invoice for order #48213?", "me"),
    ("Sure, it is attached. Total is 249.90 EUR including VAT.", "them"),
    ("Thanks. The delivery address is Lindenstrasse 12, 50674 Koeln.", "me"),
    ("Confirmed, it ships tomorrow with tracking number 7731 0042 9918.", "them"),
]
SETTINGS_ROWS = [
    ("Wi-Fi calling", "Use Wi-Fi to make and receive calls when mobile coverage is weak"),
    ("Data saver", "Reduces data usage by stopping some apps from sending or receiving data in the background"),
    ("Battery optimisation", "Apps that are not optimised may use more power while the screen is off"),
    ("Storage", "12.4 GB used of 128 GB. Free up space by deleting unused apps and files"),
]
TABLE = [("Region", "Q1", "Q2", "Q3", "Q4")] + [
    (r, *[f"{random.Random(i * 7 + j).randint(1000, 9999):,}" for j in range(4)])
    for i, r in enumerate(["North", "South", "East", "West", "Central", "Export"])
]


_WORDS = ("review figure delivery cost region contract carrier pilot number damaged attached assigned meeting closed "
          "quarter forecast supplier invoice address tracking confirm schedule budget remote parcel handled agreed asked "
          "suggested improved remained higher before after about between during without nobody everyone should would could "
          "request update policy account balance payment storage battery network message version release feature support "
          "customer manager report summary decision option result average total second third final early late weekly monthly").split()


def prose(n_words: int, seed: int) -> str:
    """Seeded, NON-repeating filler. Repeating one paragraph lets WebP-lossless exploit long-distance matches that PNG's
    32 KB window cannot, which made WebP look 16x smaller than PNG in an earlier run: an artefact of the corpus."""
    rng = random.Random(seed)
    sentences: list[str] = []
    count = 0
    while count < n_words:
        n = rng.randint(7, 15)
        words = [rng.choice(_WORDS) for _ in range(n)]
        if rng.random() < 0.3:
            words[rng.randrange(n)] = f"{rng.randint(10, 9999):,}"
        sentences.append(" ".join(words).capitalize() + ".")
        count += n
    return " ".join(sentences)


def photo_png(w: int, h: int, seed: int) -> bytes:
    """Photo-like content: smooth structure, texture and sensor noise (what makes lossless files huge)."""
    rng = np.random.default_rng(seed)
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    base = 110 + 70 * np.sin(xx / 53.0) * np.cos(yy / 71.0) + 40 * np.sin((xx + yy) / 23.0)
    rgb = np.stack([base + 20, base, base - 25], axis=-1)
    for _ in range(14):  # soft blobs
        cx, cy, r = rng.uniform(0, w), rng.uniform(0, h), rng.uniform(30, 160)
        m = np.exp(-(((xx - cx) ** 2 + (yy - cy) ** 2) / (2 * r * r)))[..., None]
        rgb += m * rng.uniform(-60, 60, size=3)
    rgb += rng.normal(0, 4.0, size=rgb.shape)  # sensor noise
    img = Image.fromarray(np.clip(rgb, 0, 255).astype(np.uint8))
    out = io.BytesIO()
    img.save(out, "PNG")
    return out.getvalue()


@dataclass
class Scene:
    name: str
    html: str
    truth: str  # the text a reader should recover
    width_css: int


def _page(body: str, bg: str, fg: str, font: str, size: int, extra: str = "") -> str:
    return f"""<!doctype html><meta charset=utf-8><style>
    html,body{{margin:0;background:#888}} #s{{box-sizing:border-box;background:{bg};color:{fg};
    font:{size}px/1.45 {font};padding:16px;}} {extra}</style><div id=s>{body}</div>"""


def scenes() -> list[Scene]:
    out: list[Scene] = []
    # Light article, body size (16 dp) and the same text at fine-print size (11 dp).
    for tag, size, w in (("article-16", 16, 392), ("article-11", 11, 392), ("article-narrow-14", 14, 200)):
        out.append(Scene(tag, _page(f"<p>{LOREM}</p>", "#ffffff", "#1c1b1f", "Inter, sans-serif", size), LOREM, w))
    out.append(Scene("serif-15", _page(f"<p>{LOREM}</p>", "#fbf7ee", "#2b2b2b", "Bitter, serif", 15), LOREM, 392))
    # Dark chat bubbles.
    bubbles = "".join(
        f"<div style='margin:8px 0;padding:10px 14px;border-radius:16px;max-width:80%;"
        f"background:{'#2f5d9e' if who == 'me' else '#3a3a3f'};margin-left:{'auto' if who == 'me' else '0'}'>{t}</div>"
        for t, who in CHAT
    )
    out.append(Scene("chat-dark-14", _page(bubbles, "#121214", "#ececf0", "Inter, sans-serif", 14), " ".join(t for t, _ in CHAT), 392))
    # Dark code.
    out.append(Scene("code-dark-12", _page(f"<pre style='margin:0;font:inherit;white-space:pre-wrap'>{CODE.replace('<', '&lt;')}</pre>",
                                         "#1e1f22", "#c9d1d9", "'DejaVu Sans Mono', monospace", 12), CODE, 392))
    # Low-contrast grey fine print on light grey (settings screens).
    rows = "".join(f"<div style='margin:10px 0'><div style='font-size:15px;color:#222'>{a}</div>"
                   f"<div style='font-size:12px;color:#777'>{b}</div></div>" for a, b in SETTINGS_ROWS)
    out.append(Scene("settings-grey-12", _page(rows, "#f4f4f6", "#222", "Inter, sans-serif", 15),
                     " ".join(f"{a} {b}" for a, b in SETTINGS_ROWS), 392))
    # Dense table.
    tbl = "<table style='border-collapse:collapse;width:100%'>" + "".join(
        "<tr>" + "".join(f"<td style='padding:3px 6px;border-bottom:1px solid #ddd'>{c}</td>" for c in row) + "</tr>"
        for row in TABLE) + "</table>"
    out.append(Scene("table-12", _page(tbl, "#ffffff", "#111", "Inter, sans-serif", 12), " ".join(" ".join(r) for r in TABLE), 392))
    # Long, full-screen-height article: exercises the long-edge cap (about 1176 x 3000 px).
    long_text = prose(330, seed=99)
    out.append(Scene("article-long-fullscreen", _page(f"<p>{long_text}</p>", "#ffffff", "#1c1b1f", "Inter, sans-serif", 15), long_text, 392))
    return out


def fullscreen_scenes() -> list[Scene]:
    """Whole-screen crops, 1440 x ~3200 px: the case the long-edge cap exists for. Three text sizes, the smallest a stress case."""
    out = []
    for size in (14, 11, 9):
        text = prose({14: 150, 11: 270, 9: 360}[size], seed=size)
        out.append(Scene(f"screen-{size}dp", _page(f"<p>{text}</p>", "#ffffff", "#1c1b1f", "Inter, sans-serif", size,
                                                 "#s{min-height:1040px}"), text, 448))
    return out


def photo_scene(png_bytes: bytes) -> Scene:
    import base64
    uri = "data:image/png;base64," + base64.b64encode(png_bytes).decode()
    caption = "Sunset over the harbour, taken on 3 June. Great light, no filter."
    html = _page(f"<img src='{uri}' style='display:block;width:100%'><p style='margin:12px 0 0'>{caption}</p>",
                 "#ffffff", "#1c1b1f", "Inter, sans-serif", 14)
    return Scene("feed-photo-14", html, caption, 392)


def render(scene: Scene, play) -> Image.Image:
    ctx = play.new_context(device_scale_factor=DSF, viewport={"width": scene.width_css + 40, "height": 800})
    page = ctx.new_page()
    page.set_content(scene.html)
    page.wait_for_timeout(150)
    png = page.locator("#s").screenshot()
    ctx.close()
    return Image.open(io.BytesIO(png)).convert("RGB")


def normalise(s: str) -> str:
    return " ".join(s.split())


def ocr_cer(img: Image.Image, truth: str) -> float:
    gray = img.convert("L")
    if np.asarray(gray).mean() < 128:  # same treatment for every variant: Tesseract reads dark-on-light best
        gray = Image.eval(gray, lambda v: 255 - v)
    # Sauvola (local) thresholding, not the default Otsu: with Otsu, one run of this script dropped a whole chat bubble
    # for a LOSSLESS image at one scale and not at the next. That is the instrument failing, not the encoding.
    text = pytesseract.image_to_string(gray, config="--psm 6 -c thresholding_method=2")
    t, r = normalise(truth), normalise(text)
    return Levenshtein.distance(t, r) / max(1, len(t))


def encode(img: Image.Image, fmt: str, q: int | None) -> tuple[bytes, float]:
    buf = io.BytesIO()
    t0 = time.perf_counter()
    if fmt == "png":
        img.save(buf, "PNG")
    elif fmt == "jpeg":
        img.save(buf, "JPEG", quality=q, subsampling=2)  # 4:2:0, the conservative case
    elif fmt == "webp-lossy":
        img.save(buf, "WEBP", quality=q, method=4)
    elif fmt == "webp-lossless":
        img.save(buf, "WEBP", lossless=True, quality=q or 75, method=4)
    else:
        raise ValueError(fmt)
    return buf.getvalue(), (time.perf_counter() - t0) * 1000


VARIANTS = [("png", None), ("webp-lossless", 75), ("jpeg", 95), ("jpeg", 90), ("jpeg", 85), ("jpeg", 80), ("jpeg", 70),
            ("jpeg", 50), ("jpeg", 30), ("webp-lossy", 90), ("webp-lossy", 80), ("webp-lossy", 50)]
CAP_VARIANTS = [("png", None), ("webp-lossless", 75), ("jpeg", 90), ("jpeg", 80), ("webp-lossy", 80)]
# Down to where legibility actually breaks (so a margin can be stated), not just the plausible range.
LONG_EDGE_CAPS = [None, 2576, 2048, 1568, 1280, 1024, 768, 512, 384]  # None = no cap; 2576 / 1568 are Anthropic's tiers, 2048 is OpenAI's box


def resize_android_like(img: Image.Image, w: int, h: int) -> Image.Image:
    """One-shot bilinear WITHOUT pre-filtering: what `Bitmap.createScaledBitmap(src, w, h, true)` does (2x2 taps per output
    pixel). PIL's own resize() low-pass filters first, so using it would flatter the app."""
    sx, sy = img.width / w, img.height / h
    return img.transform((w, h), Image.AFFINE, (sx, 0, 0, 0, sy, 0), resample=Image.BILINEAR)


MAX_SINGLE_STEP_RATIO = 2.5  # keep equal to SnipImageSizing.MAX_SINGLE_STEP_RATIO in :core


def resize_halving(img: Image.Image, w: int, h: int) -> Image.Image:
    """The rule the app ships (SnipImageSizing.shrinkSteps): halve while the remaining shrink is above 2.5x, then one final
    bilinear step to the target. Each step is the same primitive as above, so none of them shrinks by more than 2.5x."""
    cur = img
    while max(cur.width / w, cur.height / h) > MAX_SINGLE_STEP_RATIO:
        nw, nh = max(w, -(-cur.width // 2)), max(h, -(-cur.height // 2))
        cur = resize_android_like(cur, nw, nh)
    return resize_android_like(cur, w, h)


RESIZERS = {"lanczos (reference)": lambda i, w, h: i.resize((w, h), Image.LANCZOS),
            "one-shot bilinear (Android-like)": resize_android_like,
            "stepped (as shipped)": resize_halving}
RESIZE_SCALES = [0.5, 0.33, 0.25, 0.2]


def measure_one(sc: Scene, src: Image.Image, scale: float, fmt: str, q: int | None, tag: str, extra: dict) -> dict:
    w, h = max(1, round(src.width * scale)), max(1, round(src.height * scale))
    small = src if scale == 1.0 else src.resize((w, h), Image.LANCZOS)
    data, ms = encode(small, fmt, q)
    back = Image.open(io.BytesIO(data)).convert("RGB")
    if back.size != src.size:  # bring back to the original size, see module docstring
        back = back.resize(src.size, Image.LANCZOS)
    return dict(experiment=tag, scene=sc.name, src_px=f"{src.width}x{src.height}", sent_px=f"{w}x{h}", fmt=fmt, q=q or "",
                bytes=len(data), base64=(len(data) + 2) // 3 * 4, cer=round(ocr_cer(back, sc.truth), 4), enc_ms=round(ms, 1), **extra)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", default="/tmp/snip-measure")
    ap.add_argument("--only", choices=["encoding", "cap", "resize"], help="run just one experiment")
    args = ap.parse_args()
    out = Path(args.out)
    out.mkdir(parents=True, exist_ok=True)

    rows: list[dict] = []
    with sync_playwright() as pw:
        browser = pw.chromium.launch()
        if args.only in (None, "encoding"):  # Experiment A: encodings at native size (no resize), many kinds of content
            for sc in scenes() + [photo_scene(photo_png(DSF * 360, DSF * 250, 7))]:
                src = render(sc, browser)
                for fmt, q in VARIANTS:
                    rows.append(measure_one(sc, src, 1.0, fmt, q, "encoding", dict(cap="")))
        if args.only in (None, "cap"):  # Experiment B: how far a full-screen crop may be shrunk
            for sc in fullscreen_scenes():
                src = render(sc, browser)
                long_edge = max(src.size)
                for cap in LONG_EDGE_CAPS:
                    scale = 1.0 if cap is None or cap >= long_edge else cap / long_edge
                    for fmt, q in CAP_VARIANTS:
                        rows.append(measure_one(sc, src, scale, fmt, q, "cap", dict(cap=cap or "none")))
        if args.only in (None, "resize"):  # Experiment C: does the resize method matter for text?
            for sc in fullscreen_scenes()[1:]:  # 11 dp and 9 dp: the small text is what aliasing destroys first
                src = render(sc, browser)
                for scale in RESIZE_SCALES:
                    w, h = round(src.width * scale), round(src.height * scale)
                    for name, fn in RESIZERS.items():
                        data, _ = encode(fn(src, w, h), "png", None)
                        back = Image.open(io.BytesIO(data)).convert("RGB").resize(src.size, Image.LANCZOS)
                        rows.append(dict(experiment="resize", scene=sc.name, src_px=f"{src.width}x{src.height}", sent_px=f"{w}x{h}",
                                         fmt="png", q="", bytes=len(data), base64=0, cer=round(ocr_cer(back, sc.truth), 4), enc_ms=0, cap=f"{scale}:{name}"))
        browser.close()

    with open(out / "results.csv", "w", newline="") as f:
        wr = csv.DictWriter(f, fieldnames=list(rows[0]))
        wr.writeheader()
        wr.writerows(rows)

    lines: list[str] = []
    enc = [r for r in rows if r["experiment"] == "encoding"]
    if enc:
        lines += ["## A. Encodings at native size", "",
                  "| format | q | total KB (all scenes) | mean CER | worst CER | worst scene |", "|---|---|---|---|---|---|"]
        for fmt, q in VARIANTS:
            sel = [r for r in enc if r["fmt"] == fmt and r["q"] == (q or "")]
            worst = max(sel, key=lambda r: r["cer"])
            lines.append(f"| {fmt} | {q or ''} | {sum(r['bytes'] for r in sel) / 1024:.0f} | {statistics.mean(r['cer'] for r in sel):.3f} | "
                         f"{worst['cer']:.3f} | {worst['scene']} |")
        lines += ["", "Per scene (KB / CER):", "", "| scene | px | " + " | ".join(f"{f}{q or ''}" for f, q in VARIANTS) + " |",
                  "|---|---|" + "---|" * len(VARIANTS)]
        for sc in dict.fromkeys(r["scene"] for r in enc):
            sel = {(r["fmt"], r["q"]): r for r in enc if r["scene"] == sc}
            px = next(r["src_px"] for r in enc if r["scene"] == sc)
            lines.append(f"| {sc} | {px} | " + " | ".join(f"{sel[(f, q or '')]['bytes'] // 1024}K / {sel[(f, q or '')]['cer']:.2f}" for f, q in VARIANTS) + " |")
    cap = [r for r in rows if r["experiment"] == "cap"]
    if cap:
        lines += ["", "## B. Long-edge cap on full-screen crops (KB / CER; sent size in the header row of each scene)", ""]
        for sc in dict.fromkeys(r["scene"] for r in cap):
            sel = [r for r in cap if r["scene"] == sc]
            lines += [f"**{sc}** (source {sel[0]['src_px']})", "", "| cap | sent px | " + " | ".join(f"{f}{q or ''}" for f, q in CAP_VARIANTS) + " |",
                      "|---|---|" + "---|" * len(CAP_VARIANTS)]
            for c in LONG_EDGE_CAPS:
                key = c or "none"
                cells = {(r["fmt"], r["q"]): r for r in sel if r["cap"] == key}
                sent = next(iter(cells.values()))["sent_px"]
                lines.append(f"| {key} | {sent} | " + " | ".join(f"{cells[(f, q or '')]['bytes'] // 1024}K / {cells[(f, q or '')]['cer']:.2f}" for f, q in CAP_VARIANTS) + " |")
            lines.append("")
    res = [r for r in rows if r["experiment"] == "resize"]
    if res:
        lines += ["## C. Resize method (lossless PNG; CER, lower is better)", "", "| scene | scale | sent px | " + " | ".join(RESIZERS) + " |",
                  "|---|---|---|" + "---|" * len(RESIZERS)]
        for sc in dict.fromkeys(r["scene"] for r in res):
            for scale in RESIZE_SCALES:
                cells = {r["cap"].split(":", 1)[1]: r for r in res if r["scene"] == sc and r["cap"].startswith(f"{scale}:")}
                lines.append(f"| {sc} | {scale} | {next(iter(cells.values()))['sent_px']} | " + " | ".join(f"{cells[n]['cer']:.3f}" for n in RESIZERS) + " |")
    (out / "summary.md").write_text("\n".join(lines) + "\n")
    print("\n".join(lines))
    return 0


if __name__ == "__main__":
    sys.exit(main())
