# Turns the raw phone renders from render.js into the README images: lossless PNGs plus two composite strips.
# usage: python3 docs/mockup/pack.py <raw dir> <output dir>   (e.g. docs/images)
import sys, os
from PIL import Image
src, dst = sys.argv[1], sys.argv[2]
os.makedirs(dst, exist_ok=True)
def q(im, path):
    # lossless: the aurora gradients band visibly when quantised to 256 colours
    im.convert('RGBA').save(path, optimize=True, compress_level=9)
def load(n): return Image.open(f'{src}/{n}.png').convert('RGBA')
single = ['settings_screen','feature_text_edit','feature_chat','feature_snip_selection','feature_snip','feature_prompt_editor','history_screen','history_detail']
for n in single: q(load(n), f'{dst}/{n}.png')
def strip(names, path, scale, gap):
    ims = [load(n) for n in names]
    ims = [i.resize((int(i.width*scale), int(i.height*scale)), Image.LANCZOS) for i in ims]
    W = sum(i.width for i in ims) + gap*(len(ims)-1); H = max(i.height for i in ims)
    c = Image.new('RGBA', (W, H), (0,0,0,0)); x = 0
    for i in ims: c.alpha_composite(i, (x, 0)); x += i.width + gap
    q(c, path)
strip(['theme_light_settings','theme_light_edit'], f'{dst}/theme_light.png', 0.6, 28)
strip(['settings_screen','feature_text_edit','feature_snip','history_screen'], f'{dst}/overview.png', 0.5, 24)
for f in sorted(os.listdir(dst)): print(f, os.path.getsize(f'{dst}/{f}')//1024, 'KB', Image.open(f'{dst}/{f}').size)
