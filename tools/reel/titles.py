"""python titles.py outDir : the reel's overlays, transparent PNGs at the video's size:
the hook, the formula names, the closing card."""
import sys
from PIL import Image,ImageDraw,ImageFont,ImageFilter
import os
O=sys.argv[1].rstrip('/')+'/'; os.makedirs(O,exist_ok=True)
FB='C:/Windows/Fonts/bahnschrift.ttf'
def font(px,style): f=ImageFont.truetype(FB,px); f.set_variation_by_name(style); return f
TXT={'fr':dict(hook=['RIEN N\'EST MODÉLISÉ.','CE SONT DES ÉQUATIONS.'],sub='FRACTALES 3D ANIMÉES'),'en':dict(hook=['NOTHING HERE IS MODELED.','IT\'S ALL EQUATIONS.'],sub='ANIMATED 3D FRACTALS')}
NAMES={'NOVA':'RIEMANN SPHERE','CORAL':'BENESI PINE TREE','NAUTILUS':'QUATERNION JULIA','BONES':'BENESI MAG BULB','RINGS':'KALI BULB'}
def card(size,items,out):
    """items: (text, font, centre x or left x, y, anchor); white on a soft shadow, so that it reads on any image"""
    a=Image.new('RGBA',size); sh=Image.new('L',size); ds=ImageDraw.Draw(sh); d=ImageDraw.Draw(a)
    for t,f,x,y,an in items: ds.text((x,y),t,font=f,fill=255,anchor=an,stroke_width=3)
    sh=sh.filter(ImageFilter.GaussianBlur(14)).point(lambda v:min(215,int(v*1.7))); a.putalpha(sh); d=ImageDraw.Draw(a)
    for t,f,x,y,an in items: d.text((x,y),t,font=f,fill=(255,255,255,255),anchor=an)
    a.save(out)
def fit(txts,style,width,px):
    while max(font(px,style).getlength(t) for t in txts)>width: px-=2
    return font(px,style)
for fmt,(w,h) in {'V':(1080,1920),'H':(1920,1080)}.items():
    v=fmt=='V'
    for lang,t in TXT.items():
        f=fit(t['hook'],'Bold',w*(.84 if v else .6),110); y=h*(.24 if v else .80); g=f.size*1.22
        card((w,h),[(l,f,w//2,y+i*g,'mm') for i,l in enumerate(t['hook'])],O+f'hook_{fmt}_{lang}.png')
        f=fit(['FRACTALIZ3R'],'Bold',w*(.80 if v else .5),190); g=fit([t['sub']],'SemiLight',w*(.62 if v else .36),64)
        y=h*(.40 if v else .47); card((w,h),[('FRACTALIZ3R',f,w//2,y,'mm'),(t['sub'],g,w//2,y+f.size*.95,'mm')],O+f'end_{fmt}_{lang}.png')
    for n,l in NAMES.items():
        f=font(40 if v else 34,'SemiBold'); card((w,h),[(l,f,w//2 if v else 80,h*.735 if v else h-70,'mm' if v else 'ls')],O+f'name_{fmt}_{n}.png')
    Image.new('RGBA',(w,h),(255,255,255,80)).save(O+f'flash_{fmt}.png')
