"""The film of the sun's rays, from the frames of its shots: one after the other with a dissolve between
them, out of black at the start, a title over the first seconds, each world named once when it comes,
and at the end who made it over the last image.

python rays_montage.py out.mp4 fr|en|none shotDir[@first-last][#KEY] shotDir ... [fps=60] [step=1] [mix=0.8] [card=4.5]
                       [codec=x265|x264|av1] [crf=14] [size=WxH] [title=yes|no] [names=yes|no] [hold=0] [music=yes|no|file.wav]
shotDir holds frame_%05d.png as PresetFilm writes them (a PNG of the preset's own frames); first and last
cut a shot; KEY names the world (see NAMES), written at the bottom left for a few seconds. mix: seconds of
dissolve between two shots; card: seconds the signature stays at the end ('none' as language: no text at
all); hold: seconds the last image stays still under it. step=2 keeps one frame in two: give fps=30 with it
(30 a second from frames drawn at 60), or the film runs twice as fast.
music=yes has rays_music.py write a soundtrack whose chords change on the cuts (out.wav beside the film), a file
is taken as it is; without it the film is silent."""
import os, subprocess, sys
from collections import deque
from concurrent.futures import ThreadPoolExecutor
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

out, lang = sys.argv[1:3]
KEYS = ('fps', 'step', 'mix', 'card', 'codec', 'crf', 'size', 'title', 'names', 'hold', 'music')
shots = [a for a in sys.argv[3:] if a.split('=', 1)[0] not in KEYS]
opt = dict(a.split('=', 1) for a in sys.argv[3:] if a.split('=', 1)[0] in KEYS)
FPS, STEP = int(opt.get('fps', 60)), int(opt.get('step', 1))
MIX, CARD = float(opt.get('mix', 0.8)), float(opt.get('card', 4.5))
if lang == 'none': CARD = 0
HOLD = float(opt.get('hold', 0)) if CARD > 0 else 0      # seconds the last image stays under the signature

NAMES = dict(  # key: (fr, en)
    CATHEDRAL=('La Cathédrale  ·  Mandelbox', 'The Cathedral  ·  Mandelbox'),
    CELL120=('Polytope à 120 cellules', '120-cell'),
    CORAL=('Étoile de corail', 'Coral star'),
    HONEYCOMB=('Nid d’abeilles hyperbolique', 'Hyperbolic honeycomb'),
    SNOW=('Cristal de neige', 'Snow crystal'),
    CUBES=('Cubes sur cubes', 'Cubes on cubes'),
    SHELLS=('Coquilles emboîtées', 'Nested shells'),
    VAULT=('La Voûte sans fin', 'The Endless Vault'),
)
TEXT = dict(fr='Fractales, lumière et air : chaque image est calculée.', en='Fractals, light and air: every frame is computed.', none='')[lang]
LINK = 'github.com/warnotte/Fractaliz3r'

def frames_of(spec):
    spec = spec.split('#')[0]
    d, _, cut = spec.partition('@')                      # dir@first-last
    first, last = (int(v) if v else None for v in cut.split('-')) if cut else (None, None)
    names = sorted(n for n in os.listdir(d) if n.startswith('frame_') and n.endswith('.png'))
    return [os.path.join(d, n) for n in names if (first is None or int(n[6:-4]) >= first) and (last is None or int(n[6:-4]) <= last)][::STEP]

SEQ = [frames_of(s) for s in shots]
KEY = [s.split('#')[1] if '#' in s else '' for s in shots]
WORLDS = len({k for k in KEY if k})                       # how many worlds the film goes through: its title
COUNT = dict(fr={2: 'Deux', 3: 'Trois', 4: 'Quatre', 5: 'Cinq', 6: 'Six', 7: 'Sept', 8: 'Huit', 9: 'Neuf', 10: 'Dix'},
             en={2: 'Two', 3: 'Three', 4: 'Four', 5: 'Five', 6: 'Six', 7: 'Seven', 8: 'Eight', 9: 'Nine', 10: 'Ten'})
TITLE = '' if lang == 'none' or WORLDS not in COUNT['fr'] else (COUNT['fr'][WORLDS] + ' mondes, un soleil' if lang == 'fr' else COUNT['en'][WORLDS] + ' worlds, one sun')
for s, f in zip(shots, SEQ):
    if not f: sys.exit('no frames in ' + s)
W, H = Image.open(SEQ[0][0]).size
if 'size' in opt: W, H = (int(v) for v in opt['size'].split('x'))
U = H / 1080
X = max(0, round(MIX * FPS))                             # frames two shots share

# the film as a list of (frame of shot a, frame of shot b or None, share of b); begins[i]: where shot i is alone on screen
plan, skip, begins = [], 0, []
for i, f in enumerate(SEQ):
    body = f[skip:]
    begins.append(len(plan))
    if i < len(SEQ) - 1:
        nxt = SEQ[i + 1]; x = min(X, len(body) // 2, len(nxt) // 2)
        for a in body[:len(body) - x]: plan.append((a, None, 0.0))
        for j in range(x):
            u = (j + 1) / (x + 1); plan.append((body[len(body) - x + j], nxt[j], u * u * (3 - 2 * u)))
        skip = x
    else:
        for a in body: plan.append((a, None, 0.0))
plan += [plan[-1]] * round(HOLD * FPS)
N = len(plan)
CUTS = [(b - X / 2) / FPS for b in begins[1:]]                # the middle of each dissolve
MUSIC = opt.get('music', 'no')
if MUSIC == 'yes':
    MUSIC = os.path.splitext(out)[0] + '.wav'
    subprocess.run([sys.executable, os.path.join(os.path.dirname(os.path.abspath(__file__)), 'rays_music.py'), MUSIC, '%.3f' % (N / FPS)]
                   + ['%.3f' % c for c in CUTS], check=True)
elif MUSIC == 'no': MUSIC = None

def font(px, style):
    f = ImageFont.truetype('C:/Windows/Fonts/bahnschrift.ttf', max(8, round(px * U))); f.set_variation_by_name(style); return f

def card(items, glow=14, dark=190):
    """Text as (what colour it adds, how much it covers), with a soft dark halo so that it reads on any image;
    cut to the rows it touches."""
    sh = Image.new('L', (W, H)); tx = Image.new('L', (W, H)); ds, dt = ImageDraw.Draw(sh), ImageDraw.Draw(tx)
    for t, f, x, y, an in items:
        ds.text((x * U, y * U), t, font=f, fill=255, anchor=an, stroke_width=max(1, round(3 * U))); dt.text((x * U, y * U), t, font=f, fill=255, anchor=an)
    sh = sh.filter(ImageFilter.GaussianBlur(glow * U)).point(lambda v: min(dark, int(v * 1.6)))
    t, s = np.asarray(tx, np.float32) / 255, np.asarray(sh, np.float32) / 255
    a = t + s * (1 - t)
    rows = np.nonzero(a.max(axis=1) > 0.002)[0]
    y0, y1 = (int(rows[0]), int(rows[-1]) + 1) if len(rows) else (0, 1)
    return (t / np.maximum(a, 1e-6))[y0:y1, :, None], a[y0:y1, :, None], y0, y1

def over(im, c, strength):
    col, al, y0, y1 = c
    im[y0:y1] = im[y0:y1] * (1 - al * strength) + 255 * col * al * strength
    return im

cw = W / U / 2
SIGN = card([('FRACTALIZ3R', font(170, 'Bold'), cw, 470, 'mm'), (TEXT, font(50, 'SemiLight'), cw, 602, 'mm'), (LINK, font(40, 'SemiBold'), cw, 692, 'mm')]) if CARD > 0 else None
HEAD = card([(TITLE, font(86, 'SemiLight'), cw, 560, 'mm')]) if TITLE and opt.get('title', 'yes') == 'yes' else None
# each world's name once, when it first comes: (first frame, card)
LABELS, seen = [], set()
if lang != 'none' and opt.get('names', 'yes') == 'yes':
    for i, k in enumerate(KEY):
        if k and k in NAMES and k not in seen:
            seen.add(k)
            at = begins[i] + (round(5.2 * FPS) if i == 0 and HEAD is not None else round(0.5 * FPS))
            until = begins[i + 1] - X if i < len(SEQ) - 1 else N      # gone before the next world comes
            LABELS.append((at, card([(NAMES[k][0 if lang == 'fr' else 1], font(34, 'SemiLight'), 96, 1000, 'ls')], glow=9, dark=170), until))

def load(path):
    im = Image.open(path).convert('RGB')
    if im.size != (W, H): im = im.resize((W, H), Image.LANCZOS)
    return np.array(im, np.float32)

def smooth(x): x = min(max(x, 0.), 1.); return x * x * (3 - 2 * x)

def image(k):
    a, b, u = plan[k]
    im = load(a)
    if b is not None: im = im * (1 - u) + load(b) * u
    t, left = k / FPS, (N - 1 - k) / FPS
    im = im * smooth(t / 1.0)                             # out of black
    if HEAD is not None and 0.9 < t < 5.0:
        im = over(im, HEAD, smooth((t - 0.9) / 0.9) * smooth((5.0 - t) / 0.9))
    for at, c, until in LABELS:
        tl = (k - at) / FPS
        if 0 < tl < 3.6 and k < until and left > CARD:
            im = over(im, c, 0.92 * smooth(tl / 0.6) * smooth((3.6 - tl) / 0.6) * smooth((until - k) / FPS / 0.5))
    if SIGN is not None and left < CARD:
        f = smooth((CARD - left) / 0.8)
        im = im * (1 - 0.55 * f)                          # the picture steps back
        im = over(im, SIGN, f)
    return im * smooth(left / 0.7 + 0.0001) if left < 0.7 else im   # to black

CODEC = opt.get('codec', 'x265'); DEEP = CODEC != 'x264'
ENC = dict(x264=['-c:v', 'libx264', '-preset', 'slow', '-crf', opt.get('crf', '16'), '-profile:v', 'high'],
           x265=['-c:v', 'libx265', '-preset', 'slow', '-crf', opt.get('crf', '14'), '-tag:v', 'hvc1', '-x265-params', 'log-level=error:pools=12'],
           av1=['-c:v', 'libsvtav1', '-preset', '4', '-crf', opt.get('crf', '16'), '-g', '300', '-svtav1-params', 'tune=0:lp=12'])[CODEC]
SOUND = ['-i', MUSIC] if MUSIC else []
enc = subprocess.Popen(['ffmpeg', '-y', '-v', 'error', '-f', 'rawvideo', '-pix_fmt', 'rgb48le' if DEEP else 'rgb24', '-s', f'{W}x{H}', '-r', str(FPS), '-i', '-'] + SOUND + [
    '-vf', 'scale=out_color_matrix=bt709:out_range=tv:flags=accurate_rnd+full_chroma_int,format=' + ('yuv420p10le' if DEEP else 'yuv420p')] + ENC + [
    '-colorspace', 'bt709', '-color_primaries', 'bt709', '-color_trc', 'bt709', '-color_range', 'tv'] + (['-map', '0:v', '-map', '1:a', '-c:a', 'aac', '-b:a', '256k', '-t', f'{N / FPS:.4f}'] if MUSIC else []) + [
    '-movflags', '+faststart', out], stdin=subprocess.PIPE)
def pack(k):
    a = image(k)
    return (np.clip(a * 257 + .5, 0, 65535).astype('<u2') if DEEP else np.clip(a + .5, 0, 255).astype(np.uint8)).tobytes()
print(f'{N} frames, {N / FPS:.1f} s, {W}x{H} at {FPS} fps, {len(shots)} shots, dissolve {X} frames, cuts at ' + ' '.join('%.1f' % c for c in CUTS) + f' -> {out}', flush=True)
try:
    with ThreadPoolExecutor(6) as pool:
        ahead = deque()
        for k in range(N):
            ahead.append(pool.submit(pack, k))
            if len(ahead) >= 12: enc.stdin.write(ahead.popleft().result())
        while ahead: enc.stdin.write(ahead.popleft().result())
finally:        # a frame that fails leaves a film cut short: the encoder is closed, the run ends with an error
    enc.stdin.close(); enc.wait()
print(out, os.path.getsize(out) >> 20, 'MB', 'code', enc.returncode)
sys.exit(enc.returncode)
