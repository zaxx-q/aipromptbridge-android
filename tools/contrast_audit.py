"""WCAG 2.x contrast audit of the real colour tokens in designsystem/Color.kt (no rendering needed).

The redesign draws text on translucent glass over an aurora backdrop, so besides the flat Material pairs this also checks the
worst case for each surface: the aurora at its PEAK strength, then the glass fill (with its top light) on top of that.
Backgrounds are modelled by token strings:
  "background", "x:glassFill"          a token from the Material scheme / the extra colours
  "glass"                              page + aurora peak (violet) + glass top light  (card/row/panel surface)
  "glass:cyan" / "glass:rose"          same with the cyan / rose aurora blob underneath
  "tint:x:mint:0.24"                   a signal hue at 24 % over the page (icon chips, status labels)
Run: python3 tools/contrast_audit.py   (exit code 1 if any text/UI pair fails WCAG AA)
"""
import re, sys
from pathlib import Path

SRC = Path(__file__).resolve().parent.parent / "app/src/main/kotlin/com/aipromptbridge/designsystem/Color.kt"
s = SRC.read_text(encoding="utf-8")

def block(name):
    start = s.index(name); end = s.index("\n)", start)
    return s[start:end]

def parse(block_text):
    out = {}
    for key, a, rgb in re.findall(r"(\w+)\s*=\s*Color\(0x([0-9A-Fa-f]{2})([0-9A-Fa-f]{6})\)", block_text):
        out[key] = (int(a, 16) / 255.0, tuple(int(rgb[i:i+2], 16) for i in (0, 2, 4)))
    return out

def lin(c):
    c /= 255.0
    return c / 12.92 if c <= 0.03928 else ((c + 0.055) / 1.055) ** 2.4
def lum(rgb): r, g, b = rgb; return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
def over(fg, bg):  # alpha-composite fg (alpha, rgb) over an opaque bg rgb
    a, c = fg; return tuple(round(a * c[i] + (1 - a) * bg[i]) for i in range(3))
def ratio(fg_rgb, bg_rgb):
    l1, l2 = sorted((lum(fg_rgb), lum(bg_rgb)), reverse=True); return (l1 + 0.05) / (l2 + 0.05)

themes = {
  "light": (parse(block("val LightColors")), parse(block("val LightExtraColors"))),
  "dark":  (parse(block("val DarkColors")),  parse(block("val DarkExtraColors"))),
}

AURORA = {"violet": "auroraA", "cyan": "auroraB", "rose": "auroraC"}

def resolve(token, c, x):
    """Return the opaque RGB of a background token, or (alpha, rgb) for a foreground token."""
    page = c["background"][1]
    if token.startswith("glass"):
        blob = AURORA[token.split(":")[1]] if ":" in token else "auroraA"
        base = over(x[blob], page)                       # aurora at peak strength over the page
        base = over(x["glassStrong"], base)              # glass fill
        return over(x["glassTop"], base)                 # top light (strongest part of the panel)
    if token.startswith("tint:"):
        _, kind, name, alpha = token.split(":")
        d = x if kind == "x" else c
        return over((float(alpha), d[name][1]), page)
    d = c
    if token.startswith("x:"): d = x; token = token[2:]
    a, rgb = d[token]
    return over((a, rgb), page) if a < 1 else rgb

def resolve_fg(token, bg_rgb, c, x):
    d = c
    if token.startswith("x:"): d = x; token = token[2:]
    a, rgb = d[token]
    return over((a, rgb), bg_rgb) if a < 1 else rgb

TEXT = 4.5; UI = 3.0
# (description, foreground token, background token, threshold)
pairs = [
  # ---- flat Material pairs (sheets, dialogs, page)
  ("body text on page",                 "onBackground", "background", TEXT),
  ("body text on sheet/dialog",         "onSurface", "surfaceContainerLowest", TEXT),
  ("subtitle on page",                  "onSurfaceVariant", "background", TEXT),
  ("subtitle on sheet/dialog",          "onSurfaceVariant", "surfaceContainerLowest", TEXT),
  ("accent text (Active, links) page",  "primary", "background", TEXT),
  ("accent text in dialogs",            "primary", "surfaceContainerLowest", TEXT),
  ("error text on page",                "error", "background", TEXT),
  ("error text in dialogs",             "error", "surfaceContainerLowest", TEXT),
  ("success text on page",              "x:success", "background", TEXT),
  ("diff: inserted text",               "x:insertText", "x:insertBackground", TEXT),
  ("diff: deleted text on sheet",       "x:deleteText", "surfaceContainerLowest", TEXT),
  ("diff: deleted text on glass",       "x:deleteText", "glass", TEXT),
  # ---- glass surfaces (rows, panels, inputs) over the strongest aurora
  ("body text on glass",                "onSurface", "glass", TEXT),
  ("subtitle on glass",                 "onSurfaceVariant", "glass", TEXT),
  ("subtitle on glass over cyan aurora", "onSurfaceVariant", "glass:cyan", TEXT),
  ("subtitle on glass over rose aurora", "onSurfaceVariant", "glass:rose", TEXT),
  ("accent text on glass",              "primary", "glass", TEXT),
  ("error text on glass",               "error", "glass", TEXT),
  ("UI: field border (outline) vs page", "outline", "background", UI),
  ("UI: field border (outline) vs glass", "outline", "glass", UI),
  # ---- brand gradient capsule: white label on both ends
  ("brand capsule label vs gradient start", "x:onBrand", "x:brandStart", TEXT),
  ("brand capsule label vs gradient end",   "x:onBrand", "x:brandEnd", TEXT),
  # ---- headings (gradient text: check both stops against the page)
  ("heading gradient top on page",      "x:headingTop", "background", TEXT),
  ("heading gradient bottom on page",   "x:headingBottom", "background", TEXT),
  # ---- signal hues as text / glyphs on the page and on glass
  ("violet text on page",               "x:violet", "background", TEXT),
  ("cyan text on page",                 "x:cyan", "background", TEXT),
  ("mint text on page",                 "x:mint", "background", TEXT),
  ("amber text on page",                "x:amber", "background", TEXT),
  ("rose text on page",                 "x:rose", "background", TEXT),
  ("blue text on page",                 "x:blue", "background", TEXT),
  ("violet text on glass",              "x:violet", "glass", TEXT),
  ("cyan text on glass",                "x:cyan", "glass", TEXT),
  ("mint text on glass",                "x:mint", "glass", TEXT),
  ("amber text on glass",               "x:amber", "glass", TEXT),
  ("rose text on glass",                "x:rose", "glass", TEXT),
  ("blue text on glass",                "x:blue", "glass", TEXT),
  # ---- tinted icon chips (hue wash at its strongest, 24 %): glyph must read at 3:1
  ("UI: violet glyph on its chip",      "x:violet", "tint:x:violet:0.24", UI),
  ("UI: cyan glyph on its chip",        "x:cyan", "tint:x:cyan:0.24", UI),
  ("UI: mint glyph on its chip",        "x:mint", "tint:x:mint:0.24", UI),
  ("UI: amber glyph on its chip",       "x:amber", "tint:x:amber:0.24", UI),
  ("UI: rose glyph on its chip",        "x:rose", "tint:x:rose:0.24", UI),
  ("UI: blue glyph on its chip",        "x:blue", "tint:x:blue:0.24", UI),
  # ---- status label (accent): primary text on its own 16 % wash
  ("status label text on its wash",     "primary", "tint:c:primary:0.16", TEXT),
  ("status label (muted) on its wash",  "onSurfaceVariant", "tint:c:onSurfaceVariant:0.10", TEXT),
]

fails = 0
for theme, (c, x) in themes.items():
    print(f"\n== {theme}")
    for desc, fg, bg, need in pairs:
        bg_rgb = resolve(bg, c, x)
        fg_rgb = resolve_fg(fg, bg_rgb, c, x)
        r = ratio(fg_rgb, bg_rgb)
        ok = r >= need
        flag = "ok  " if ok else "FAIL"
        if not ok: fails += 1
        print(f"  {flag} {r:5.2f}:1  (need {need:g})  {desc}")
print(f"\n{fails} failing pair(s)")
sys.exit(1 if fails else 0)
