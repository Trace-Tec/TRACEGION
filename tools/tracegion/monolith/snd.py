"""The app's own sounds, made from sines and noise: short, soft and quiet, as they are heard hundreds of times an evening."""
import numpy as np, wave, sys, os
SR=48000
def t(d): return np.arange(int(SR*d))/SR
def env(n,a,d): 
    x=np.arange(n)/SR; return np.minimum(1,x/a)*np.exp(-np.maximum(0,x-a)/d)
def tone(f,d,a=.002,dec=.05,f2=None,det=0):
    x=t(d); fr=np.full_like(x,f) if f2 is None else f*(f2/f)**(x/d)
    ph=2*np.pi*np.cumsum(fr)/SR; y=np.sin(ph)
    if det: y=.6*y+.4*np.sin(ph*(1+det))
    return y*env(len(x),a,dec)
def put(b,y,at,g,pan=0):
    i=int(at*SR); n=min(len(y),len(b)-i); b[i:i+n,0]+=y[:n]*g*(1-pan)**.5; b[i:i+n,1]+=y[:n]*g*(1+pan)**.5
def space(b,wet=.25,length=.5,seed=1):
    r=np.random.default_rng(seed); n=int(SR*length); out=b.copy()
    for c in(0,1):
        ir=r.standard_normal(n)*np.exp(-np.arange(n)/SR/(length/5)); k=np.exp(-np.arange(80)/14.); ir=np.convolve(ir,k/k.sum())[:n]; ir/=np.sqrt((ir**2).sum())
        N=len(b)+n; w=np.fft.irfft(np.fft.rfft(b[:,c],N)*np.fft.rfft(ir,N))[:len(b)]; out[:,c]+=wet*w
    return out
def save(name,b,peak):
    f=int(.02*SR); b[-f:]*=np.linspace(1,0,f)[:,None]; b=b/np.abs(b).max()*peak
    with wave.open(f'{sys.argv[1]}/{name}.wav','wb') as w: w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR); w.writeframes((b*32767).astype('<i2').tobytes())
def buf(d): return np.zeros((int(SR*d),2))
b=buf(.16); put(b,tone(1175,.09,.001,.014),0,1); put(b,tone(2350,.06,.001,.007),0,.25); put(b,tone(294,.09,.002,.02),0,.35); save('move',space(b,.10,.14),.16)
b=buf(.55); put(b,tone(587,.3,.002,.07,det=.004),0,.8,-.2); put(b,tone(880,.4,.002,.10,det=.004),.055,.8,.2); put(b,tone(1760,.3,.002,.05),.055,.2); save('select',space(b,.30,.45),.30)
b=buf(.45); put(b,tone(880,.2,.002,.05,f2=784),0,.6,.2); put(b,tone(523,.3,.002,.08),.05,.8,-.2); save('back',space(b,.28,.35),.24)
b=buf(.7); r=np.random.default_rng(3); n=r.standard_normal(int(SR*.4)); k=np.hanning(60); n=np.convolve(n,k/k.sum(),'same')*np.hanning(len(n)); put(b,n*2.2,0,.35); put(b,tone(196,.6,.06,.16,f2=294,det=.006),0,.8); put(b,tone(1175,.4,.01,.10),.14,.22,.3); save('menu',space(b,.35,.55),.26)
b=buf(3.6)
for i,(f,p) in enumerate(((73.4,0),(110,-.3),(146.8,.3),(220,-.5),(293.7,.5),(440,0))): put(b,tone(f,3.4,.35+.12*i,1.0,det=.003),.05*i,1/(1+i*.55),p)
for i,f in enumerate((1175,1760,2349)): put(b,tone(f,1.6,.004,.35),.95+.16*i,.10,(-.4,.4,0)[i])
save('start',space(b,.55,1.8),.42)
