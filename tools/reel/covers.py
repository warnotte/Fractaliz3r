"""python covers.py image out.jpg WxH "TEXT" [cx cy zoom] : a cover from one large render.

The image is cropped to WxH around (cx, cy), given as fractions of it, zoom 1 being the largest
crop that fits; the text goes at the bottom, in the reel's lettering, on a soft shade.
"""
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

FONT = 'C:/Windows/Fonts/bahnschrift.ttf'


def font(px):
    f = ImageFont.truetype(FONT, px)
    f.set_variation_by_name('Bold')
    return f


def crop(im, w, h, cx, cy, zoom):
    s = min(im.width / w, im.height / h) / zoom
    cw, ch = w * s, h * s
    x = min(max(cx * im.width - cw / 2, 0), im.width - cw)
    y = min(max(cy * im.height - ch / 2, 0), im.height - ch)
    return im.resize((w, h), Image.LANCZOS, (x, y, x + cw, y + ch))


def cover(src, dst, size, text, cx=.5, cy=.5, zoom=1.0):
    w, h = map(int, size.split('x'))
    im = crop(Image.open(src).convert('RGB'), w, h, cx, cy, zoom)
    if text:
        vertical = h > w
        px = 400
        while font(px).getlength(text) > w * (.84 if vertical else .60):
            px -= 2
        f, y = font(px), h * (.66 if vertical else .86)
        shade = Image.new('L', (w, h))
        ImageDraw.Draw(shade).text((w / 2, y), text, font=f, fill=255, anchor='mm', stroke_width=10)
        shade = shade.filter(ImageFilter.GaussianBlur(w / 45)).point(lambda v: min(225, int(v * 1.6)))
        im.paste((0, 0, 0), mask=shade)
        ImageDraw.Draw(im).text((w / 2, y), text, font=f, fill=(255, 255, 255), anchor='mm')
    im.save(dst, quality=93)


if __name__ == '__main__':
    a = sys.argv[1:]
    cover(*a[:4], *map(float, a[4:7]))
