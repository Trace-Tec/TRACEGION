import numpy as np, json
from PIL import Image, ImageDraw, ImageFilter, ImageFont
R='app/src/main/res/drawable-nodpi/'
rng=np.random.default_rng(7)
# space
W,H=1280,720; y,x=np.mgrid[0:H,0:W].astype(np.float32); u=x/W; v=y/H
def noise(sc,oct=5):
    o=np.zeros((H,W),np.float32); a=1;t=0
    for k in range(oct):
        n=int(sc*2**k)+2; g=(rng.random((max(3,n*9//16+2),n))*255).astype('uint8')
        o+=a*np.asarray(Image.fromarray(g).resize((W,H),Image.BICUBIC),np.float32)/255; t+=a; a*=.55
    return o/t
base=np.stack([.012+.008*v,.018+.004*v,.040+.012*(1-v)],2)
def cloud(cx,cy,rx,ry,col,amp,sc):
    d=np.exp(-(((u-cx)/rx)**2+((v-cy)/ry)**2)); n=np.clip(noise(sc)*2.2-.75,0,1.2); return (d*n*amp)[...,None]*np.array(col,np.float32)
I=base+cloud(.80,.18,.34,.42,(.05,.32,.50),.42,5)+cloud(.62,.42,.30,.30,(.26,.13,.52),.34,6)+cloud(.12,.92,.36,.34,(.16,.10,.44),.36,5)+cloud(.30,.10,.30,.22,(.04,.16,.32),.34,5)
S=np.zeros((H,W),np.float32)
for n,b in ((900,.22),(260,.45),(50,.85)):
    S[rng.integers(0,H,n),rng.integers(0,W,n)]+=b*rng.uniform(.5,1,n)
big=np.asarray(Image.fromarray((np.clip(S,0,1)*255).astype('uint8')).filter(ImageFilter.GaussianBlur(.9)),np.float32)/255
tint=np.where(rng.random((H,W,1))>.5,np.array([.80,.92,1.]),np.array([.92,.86,1.])).astype(np.float32)
I=I+(S*.9+big*2.6)[...,None]*tint
I+= (rng.random((H,W,1))-.5)*.006
Image.fromarray((np.clip(I,0,1)*255).astype('uint8')).save(R+'monolith_space.webp',quality=88,method=6)
Image.fromarray((np.clip(I,0,1)*255).astype('uint8')).save('space.png')
Image.open('steel.png').convert('RGB').resize((176,1000)).save(R+'monolith_steel.webp',quality=88,method=6)
# loading scene
W,H=1920,1080; L=lambda n: np.asarray(Image.open(''+n).convert('RGB'),np.float32)/255
full,calm=L('full.png'),L('calm.png'); yy=np.arange(H); g=(1-.86*np.clip((yy-700)/200,0,1))[:,None,None]; full=full*g; calm=calm*g
sv=lambda a,n,q=90: Image.fromarray((np.clip(a,0,1)*255).astype('uint8')).save(R+n,quality=q,method=6)
sv(calm,'monolith_scene.webp',90)
d=np.clip(full-calm,0,1)[620:1080]; d[:8]*=np.linspace(0,1,8)[:,None,None]
Image.fromarray((d*255).astype('uint8')).resize((960,230),Image.LANCZOS).save(R+'monolith_cracks.webp',quality=88,method=6)
P=[(a*W,b*H) for a,b in json.load(open('ptsfull.json'))]
lp=lambda a,b,t:(a[0]+(b[0]-a[0])*t,a[1]+(b[1]-a[1])*t)
b=[lp(P[i],P[i+4],k) for i,k in enumerate((.034,.034,.05,.062))]
paths=[[b[3],P[7],P[4]],[b[0],P[4]],[b[1],P[5],P[4]]]; print([[tuple(round(c,1) for c in p) for p in q] for q in paths])
x0,x1,y0,y1=720,1200,0,880
im=Image.new('L',(x1-x0,y1-y0),0); dr=ImageDraw.Draw(im)
for q in paths:
    for a,z in zip(q,q[1:]): dr.line([a[0]-x0,a[1]-y0,z[0]-x0,z[1]-y0],fill=255,width=4)
bl=lambda s:np.asarray(im.filter(ImageFilter.GaussianBlur(s)),np.float32)/255
mix=np.linspace(1,0,y1-y0)[:,None,None]; cy=np.array([.31,.89,1]); vi=np.array([.62,.42,1]); col=cy*(1-mix*.75)+vi*mix*.75
G=bl(0)[...,None]*np.array([.85,1,1])*.8+bl(6)[...,None]*2.4*col*.45+bl(26)[...,None]*4.5*col*.34
Image.fromarray((np.clip(G,0,1)*255).astype('uint8')).resize((240,440),Image.LANCZOS).save(R+'monolith_glow.webp',quality=92,method=6)
def F(s,w):
    f=ImageFont.truetype('Mont.ttf',s); f.set_variation_by_axes([w]); return f
def word(t,f,track,yy,box):
    im=Image.new('L',(W,H),0); d=ImageDraw.Draw(im); ws=[d.textlength(c,font=f) for c in t]; tot=sum(ws)+track*(len(t)-1); x=(W-tot)/2
    for c,w in zip(t,ws): d.text((x,yy),c,font=f,fill=255,anchor='ls'); x+=w+track
    return im
ramp=np.interp(yy,[840,884,893,910,936],[1.0,.80,.42,.62,.95])[:,None]*np.array([[.95,.98,1.06]])
def out(im,colr,n,c):
    a=np.zeros((H,W,4),np.uint8); a[...,:3]=(np.clip(colr,0,1)*255).astype('uint8')[:,None,:]; a[...,3]=np.asarray(im); o=Image.fromarray(a).crop(c); print(n,im.getbbox()); o.save(R+n,quality=95,method=6)
m=word('MONOLITH',F(124,800),34,934,0); out(m,ramp,'monolith_name.webp',(480,836,1440,942))
t=word('by TraceTec',F(40,500),7,1008,0); out(t,np.tile(np.array([[.66,.76,.92]]),(H,1)),'monolith_maker.webp',(780,964,1140,1024))
