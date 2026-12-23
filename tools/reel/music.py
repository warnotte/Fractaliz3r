"""python music.py out.wav : an original soundtrack, synthesised here. 120 BPM, D minor, 36 s that loop;
an impact on every cut of the reel (2 8 14 20 24 32 s)."""
import sys
import numpy as np
from scipy.signal import butter,sosfilt,fftconvolve
from scipy.io import wavfile
SR=48000; L=36*SR; rng=np.random.default_rng(3); CUTS=[2,8,14,20,24,32]
mix=np.zeros((L,2)); duck=np.ones(L)
def add(bus,sig,t,g=1.0,pan=0.0):
    """placed at t; what runs past the end comes back at the start, so that the film loops"""
    if sig.ndim==1: sig=np.stack([sig*np.cos((pan+1)*np.pi/4),sig*np.sin((pan+1)*np.pi/4)],1)*1.2
    i=(int(round(t*SR))+np.arange(len(sig)))%L; np.add.at(bus,i,sig*g)
def flt(x,f,kind='low',o=2): return sosfilt(butter(o,np.array(f)/(SR/2),kind,output='sos'),x,axis=0)
def t_(d): return np.arange(int(d*SR))/SR
def note(n): return 440*2**((n-69)/12)
def saw(f,d,det=0): return 2*((t_(d)*f*(1+det)+rng.random())%1)-1
def env(d,a,r): t=t_(d); return np.minimum(1,t/a)*np.minimum(1,np.maximum(0,(d-t)/r))
def sweep(x,f0,f1,n=24):
    """a low-pass that opens from f0 to f1, in overlapping slices"""
    out=np.zeros_like(x); N=len(x); h=N//n+1; w=np.hanning(2*h)
    for k in range(-1,n):
        a=max(0,k*h); b=min(N,(k+2)*h); pre=max(0,a-2048)
        if a>=b: continue
        out[a:b]+=flt(x[pre:b],min(20000,f0*(f1/f0)**(np.clip(k+1,0,n)/n)))[a-pre:]*w[a-k*h:a-k*h+b-a][(slice(None),)+(None,)*(x.ndim-1)]
    return out
# reverb: three seconds of decaying noise, dark
ir=rng.normal(size=(3*SR,2))*np.exp(-t_(3)*2.4)[:,None]; ir=flt(flt(ir,5200),180,'high'); ir/=np.sqrt((ir**2).sum(0))
def verb(x):
    y=np.stack([fftconvolve(x[:,c],ir[:,c]) for c in (0,1)],1); y[:len(y)-L]+=y[L:]; return y[:L]
kick_t=[t for t in np.arange(2,32,.5) if not(19<=t<20 or 23.5<=t<24 or 31<=t<32)]
for t in kick_t:
    i=int(t*SR); n=int(.34*SR); s=t_(.34)/.34; duck[i:i+n]=np.minimum(duck[i:i+n],(.28+.72*s**1.4)[:len(duck[i:i+n])])
d=.42; t=t_(d); kick=np.sin(2*np.pi*(46*t+ (150-46)/34*(1-np.exp(-34*t))))*np.exp(-6.2*t)+.25*flt(rng.normal(size=len(t)),3000,'high')*np.exp(-260*t)
drums=np.zeros((L,2)); pads=np.zeros((L,2)); arp=np.zeros((L,2)); fx=np.zeros((L,2)); bass=np.zeros((L,2))
for t0 in kick_t: add(drums,np.tanh(1.7*kick),t0,.50)
for k,t0 in enumerate(np.arange(2,32,.25)):          # hats off the beat, a clap on 2 and 4 from the third shot
    if t0>=8 and k%2==1:
        s=t_(.07); add(drums,flt(rng.normal(size=len(s)),7500,'high')*np.exp(-60*s),t0,.42,.3*(-1)**(k//2))
for t0 in np.arange(2.5,32,1):
    if t0>=14 and not 31<=t0<32: s=t_(.22); add(drums,flt(rng.normal(size=(len(s),2)),[900,6500],'band')*np.exp(-19*s)[:,None],t0,.75)
CH=[(50,57,62,65),(46,53,58,65),(53,57,60,65),(48,55,60,64)]       # Dm Bb F C
for b in range(18):
    c=CH[b%4] if b!=16 and b!=17 else CH[0]; big=1<=b<16
    x=np.zeros((int(2.15*SR),2))
    for n in c:
        for dt in (-.0085,-.004,.0035,.0078):
            s=saw(note(n+(12 if b>=7 else 0)),2.15,dt); p=np.sign(dt)*.7; x+=np.stack([s*(1-p),s*(1+p)],1)
    f=1100*2**(2.8*min(1,b/13)) if big else 900
    add(pads,flt(x,f)*env(2.15,.06,.15)[:,None],2*b,.070 if big else .060)
    for k in range(8 if big else 0):
        s=t_(.24); f0=note(c[0]-12); w=np.tanh(2.2*(np.sin(2*np.pi*f0*s)+.45*saw(f0,.24))); add(bass,flt(w,500+110*b)*env(.24,.004,.05),2*b+.25*k,.17 if k%2 else .11)
PAT=[0,2,3,1,2,3,0,3,1,3,2,0,3,1,2,3]
for b in range(18):
    for k in range(16):
        n=CH[b%4 if b<16 else 0][PAT[(k+b)%16]]+12*(1+((k*5+b)%7==0)); g=.34*(.35 if b==0 else .55 if b>=16 else min(1,.5+b/16)); s=t_(.3)
        w=np.sin(2*np.pi*note(n)*s+1.7*np.exp(-14*s)*np.sin(2*np.pi*note(n)*2.0*s))*np.exp(-13*s)
        for e,(dt,gg) in enumerate(((0,1),(.375,.42),(.75,.2))): add(arp,w,2*b+.125*k+dt,g*gg,(.5 if (k+e)%2 else -.5))
for c in CUTS:                                          # an impact on each cut, a riser into it
    s=t_(2.6); boom=np.sin(2*np.pi*(31*s+22*(1-np.exp(-5*s))))*np.exp(-1.9*s); add(fx,np.tanh(2*boom),c,.42 if c!=20 else .32)
    s=t_(1.8); add(fx,flt(rng.normal(size=(len(s),2)),1800,'high')*np.exp(-3.2*s)[:,None],c,.30)
    d=1.9 if c in(2,24,32) else .95; s=t_(d); r=sweep(rng.normal(size=(len(s),2)),300,9000)*((s/d)**2.6)[:,None]; add(fx,r,c-d,.42)
    q=np.sin(2*np.pi*np.cumsum(note(62)*2**(s/d*1.0))/SR)*(s/d)**3; add(fx,q,c-d,.09)
s=t_(36); drone=sum(np.sin(2*np.pi*round(f*36)/36*s+p)*(.6+.4*np.sin(2*np.pi*k*s/36+p)) for f,p,k in((36.71,0,2),(73.42,1,3),(110.0,2,5),(146.8,.5,4)))
add(pads,drone,0,.035)
m=drums*.9+(pads+bass)*duck[:,None]+arp*(.55+.45*duck[:,None])+fx+verb(pads*.35*duck[:,None]+arp*.55+fx*.22+flt(drums,900,'high')*.10)*.55
m=flt(m,28,'high'); m=np.tanh(m*1.05/np.percentile(np.abs(m),99.7))*.86
wavfile.write(sys.argv[1],SR,(m*32767).astype(np.int16))
