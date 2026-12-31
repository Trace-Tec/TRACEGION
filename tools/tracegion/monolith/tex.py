import numpy as np
from PIL import Image, ImageFilter
r=np.random.default_rng(5)
# brushed dark steel for the menu: long vertical streaks, bright band at its edge
w,h=176,1000
n=r.standard_normal((h+400,w)); k=np.exp(-np.arange(400)/90.); f=np.fft.irfft(np.fft.rfft(n,axis=0)*np.fft.rfft(k,h+400)[:,None],h+400,axis=0)[200:200+h]; f=(f-f.mean())/f.std()
x=np.linspace(0,1,w)[None,:]; y=np.linspace(0,1,h)[:,None]
b=.085+.26*np.exp(-((x-.20)/.10)**2)+.13*np.exp(-((x-.80)/.09)**2)+.20*np.exp(-((y-.16-.16*x)/.10)**2)+.15*np.exp(-((y-.66+.18*x)/.13)**2)
b=np.clip(b*(1+.045*f),0,1)
c=np.stack([b*.84,b*.98,b*1.28],-1); Image.fromarray((np.clip(c,0,1)*255).astype('uint8')).save('steel.png')
