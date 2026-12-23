"""python montage.py framesDir outDir [V|H ...] : the reel, from the frames of its shots.

Each shot is an animated preset (Films tab, FILM_REEL_*; the _V ones are vertical) exported as
PNG frames, by the application's Export tab or by the PresetFilm harness, into framesDir/<SHOT>.
This cuts them on the music, lays the titles and encodes: French and English, with the music and
silent (to lay a sound of the network's own library), and a light copy for messengers.
Needs FFmpeg, and Python with numpy, scipy and Pillow.
"""
import os
import shutil
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
FPS = 24
#      shot, first frame, frames: the spin ends the film and starts it, so that it loops
CUT = [('PORTAL', 96, 48), ('NOVA', 0, 144), ('CORAL', 0, 144), ('NAUTILUS', 0, 144),
       ('BONES', 0, 96), ('RINGS', 0, 192), ('PORTAL', 0, 96)]
TOTAL = sum(n for _, _, n in CUT)


def ff(*a):
    subprocess.run(['ffmpeg', '-y', '-loglevel', 'error', *map(str, a)], check=True)


def sequence(frames, fmt, work):
    """The frames of the whole reel in one numbered directory (hard links, nothing is copied)."""
    d = f'{work}/seq_{fmt}'
    shutil.rmtree(d, ignore_errors=True)
    os.makedirs(d)
    k = 0
    for shot, first, n in CUT:
        src = f'{frames}/{shot}' + ('_V' if fmt == 'V' else '')
        for i in range(first, first + n):
            os.link(f'{src}/frame_{i:05d}.png', f'{d}/{k:05d}.png')
            k += 1
    return d


def cues(fmt, lang):
    """(overlay, seconds in, seconds out)"""
    out, t = [], 0
    for shot, _, n in CUT:
        if t:
            out.append((f'flash_{fmt}', t, t + .34))       # a soft flash on the cut, with the impact
        if shot == 'NOVA':
            out.append((f'name_{fmt}_{shot}', 4.1, t + n / FPS - .35))
        elif shot != 'PORTAL':
            out.append((f'name_{fmt}_{shot}', t + .35, t + 3.4))
        t += n / FPS
    return out + [(f'hook_{fmt}_{lang}', .12, 3.7), (f'end_{fmt}_{lang}', 32.6, 35.75)]


def encode(seq, titles, fmt, lang, music, dst, size=None, rate=None):
    cs = cues(fmt, lang)
    a = ['-framerate', FPS, '-i', f'{seq}/%05d.png']
    for c, _, _ in cs:
        a += ['-loop', 1, '-framerate', FPS, '-t', TOTAL / FPS, '-i', f'{titles}/{c}.png']
    g, last = [], '0:v'
    for k, (c, i, o) in enumerate(cs, 1):
        rise = '' if c.startswith('flash') else f'fade=in:st={i}:d=0.22:alpha=1,'
        g.append(f'[{k}:v]format=rgba,{rise}fade=out:st={o - .3:.2f}:d=0.3:alpha=1[t{k}]')
        g.append(f"[{last}][t{k}]overlay=enable='between(t,{i},{o})':format=gbrp[v{k}]")
        last = f'v{k}'
    g.append(f'[{last}]' + (f'scale={size}:flags=lanczos,' if size else '')
             + 'scale=out_color_matrix=bt709:out_range=tv,format=yuv420p[v]')
    if music:
        a += ['-i', music]
    a += ['-filter_complex', ';'.join(g), '-map', '[v]']
    if music:
        a += ['-map', f'{len(cs) + 1}:a', '-c:a', 'aac', '-b:a', '128k' if rate else '256k', '-ar', 48000]
    a += ['-c:v', 'libx264', '-preset', 'slow', '-profile:v', 'high', '-g', FPS * 2, '-colorspace', 'bt709',
          '-color_primaries', 'bt709', '-color_trc', 'bt709', '-color_range', 'tv']
    a += ['-b:v', rate, '-maxrate', rate, '-bufsize', rate] if rate else ['-crf', 17, '-maxrate', '24M', '-bufsize', '48M']
    ff(*a, '-frames:v', TOTAL, '-movflags', '+faststart', dst)
    print(dst, os.path.getsize(dst) >> 20, 'MB', flush=True)


if __name__ == '__main__':
    frames, out = sys.argv[1:3]
    work = os.path.dirname(os.path.abspath(frames)).replace(os.sep, '/') + '/montage'   # beside the frames, not among the videos
    os.makedirs(out, exist_ok=True)
    os.makedirs(work, exist_ok=True)
    subprocess.run([sys.executable, HERE + '/titles.py', work + '/titles'], check=True)
    if not os.path.exists(work + '/music.wav'):
        subprocess.run([sys.executable, HERE + '/music.py', work + '/raw.wav'], check=True)
        ff('-i', work + '/raw.wav', '-af', 'loudnorm=I=-14:TP=-1.2:LRA=11', '-ar', 48000, work + '/music.wav')
    for fmt in sys.argv[3:] or ['V', 'H']:
        seq = sequence(frames, fmt, work)
        n = 'vertical' if fmt == 'V' else 'horizontal'
        for lang in ('fr', 'en'):
            encode(seq, work + '/titles', fmt, lang, work + '/music.wav', f'{out}/reel_{n}_{lang}.mp4')
            encode(seq, work + '/titles', fmt, lang, None, f'{out}/reel_{n}_{lang}_sans_musique.mp4')
        encode(seq, work + '/titles', fmt, 'fr', work + '/music.wav', f'{out}/reel_{n}_leger.mp4',
               '720:1280' if fmt == 'V' else '1280:720', '1900k')
