import bpy, math, sys, json, random
from mathutils import Vector
W,H,S,OUT=int(sys.argv[1]),int(sys.argv[2]),int(sys.argv[3]),sys.argv[4]
MODE=sys.argv[5] if len(sys.argv)>5 else 'full'
SC={
 'steel':  dict(text='2002, Jan.', shape='pillar', metal=(.62,.66,.74), rough=(.13,.24), sand=(.16,.085,.060), sun=(1,.62,.42), se=5.5, planet=(74,170,62,30), cam=(2.6,-13.2,1.5), look=(-2.4,0,4.0), lens=24, tw=1, seam=0),
 'obsidian':dict(text='TraceTec', shape='slab', metal=(.030,.036,.055), rough=(.06,.12), sand=(.34,.38,.46), sun=(.62,.78,1), se=4.2, planet=(-86,170,70,24), cam=(-3.4,-14.5,1.3), look=(2.2,0,4.1), lens=23, tw=1, seam=1),
 'twin':   dict(text='Trace', shape='twin', metal=(.70,.58,.50), rough=(.16,.30), sand=(.20,.060,.036), sun=(1,.50,.28), se=6, planet=(30,190,96,16), cam=(3.4,-14.2,1.2), look=(-1.6,0,4.2), lens=22, tw=1, seam=0),
 'spire':  dict(text='TraceTec', shape='spire', metal=(.66,.68,.80), rough=(.09,.18), sand=(.10,.075,.17), sun=(.80,.66,1), se=5, planet=(-60,150,48,34), cam=(-2.6,-14.6,1.4), look=(2.6,0,4.6), lens=22, tw=1, seam=1),
 'broken': dict(text='Trace', shape='broken', metal=(.10,.115,.15), rough=(.12,.26), sand=(.30,.40,.46), sun=(.70,.92,1), se=4, planet=(84,180,84,40), cam=(2.8,-14.8,1.3), look=(-2.2,0,4.4), lens=22, tw=1, seam=1),
 'gate':   dict(text='2002, Jan.', shape='gate', metal=(.50,.55,.64), rough=(.10,.20), sand=(.23,.15,.085), sun=(1,.74,.48), se=5, planet=(4,160,30,26), cam=(-4.6,-16.5,1.3), look=(-.6,0,4.0), lens=22, tw=1, seam=0),
 # a letter on each of five
 'letters':dict(text='T', shape='letters', ink=5, metal=(.20,.23,.32), rough=(.10,.20), sand=(.12,.17,.30), sun=(.72,.84,1), se=5, planet=(70,170,74,26), cam=(-3.2,-17.5,1.5), look=(.3,0,3.7), lens=22, tw=1, seam=0, rings=1),
 # still water, and everything twice
 'mirror': dict(text='TraceTec', shape='slab', metal=(.55,.60,.72), rough=(.08,.16), sand=(.30,.20,.34), sun=(1,.60,.70), se=5, planet=(-70,170,58,30), cam=(3.6,-17.5,2.0), look=(-1.4,0,3.2), lens=22, tw=1, seam=1, water=1),
 # the top of a pyramid lifts off
 'pyramid':dict(text='2002, Jan.', shape='pyramid', metal=(.74,.60,.36), rough=(.12,.24), sand=(.36,.24,.11), sun=(1,.80,.50), se=6, planet=(-88,180,86,20), cam=(-2.2,-19,1.4), look=(1.6,0,4.0), lens=22, tw=1, seam=0, size=.62, at=.55),
 # it never touches the ground
 'float':  dict(text='Trace', shape='float', ink=6, at=.46, size=.56, metal=(.045,.055,.085), rough=(.05,.12), sand=(.06,.20,.20), sun=(.55,1,.90), se=4.4, planet=(78,170,60,28), cam=(-3.0,-15.6,1.2), look=(2.0,0,4.6), lens=22, tw=1, seam=1),
 # a circle of them, a gate to somewhere
 'ring':   dict(text='TRACETEC', shape='ring', metal=(.58,.62,.72), rough=(.10,.20), sand=(.26,.085,.12), sun=(1,.52,.52), se=5, planet=(0,170,50,30), cam=(-1.6,-19,1.5), look=(.5,0,4.6), lens=22, tw=1, seam=0, size=.5, at=.5),
 # twelve in a row, one for each month: the first is lit
 'months': dict(text='JAN 2002', shape='months', ink=7, at=.17, size=.27, metal=(.52,.58,.72), rough=(.10,.22), sand=(.20,.22,.28), sun=(.90,.92,1), se=5, planet=(-60,175,92,18), cam=(-4.6,-13.5,1.4), look=(1.8,3,3.7), lens=20, tw=1, seam=1, rings=1),
}
NAME=MODE.split(':')[1] if ':' in MODE else 'steel'; Q=SC[NAME]
if MODE.startswith('desert') and len(sys.argv)<7: sys.argv.append(Q['text'])
bpy.ops.wm.read_factory_settings(use_empty=True)
sc=bpy.context.scene; sc.render.engine='CYCLES'; sc.cycles.samples=S; sc.cycles.use_denoising=True; sc.cycles.max_bounces=6
sc.render.resolution_x=W; sc.render.resolution_y=H; sc.render.filepath=OUT; sc.render.image_settings.file_format='PNG'
sc.view_settings.view_transform='AgX'
try: sc.view_settings.look='AgX - Medium High Contrast'
except Exception as e: print(e)
def nt(m): m.use_nodes=True; return m.node_tree.nodes,m.node_tree.links
def mat(n): 
    m=bpy.data.materials.new(n); return (m,)+nt(m)
# --- world: deep space with a soft nebula
w=bpy.data.worlds.new('w'); sc.world=w; N,L=nt(w)
bg=N.get('Background') or N.new('ShaderNodeBackground'); tc=N.new('ShaderNodeTexCoord')
def noise(scale,det=6,dist=0.6,src=None):
    n=N.new('ShaderNodeTexNoise'); n.inputs['Scale'].default_value=scale; n.inputs['Detail'].default_value=det; n.inputs['Distortion'].default_value=dist; L.new(tc.outputs['Generated'],n.inputs['Vector']); return n
def ramp(src,stops,NN=None,LL=None):
    NN=NN or N; LL=LL or L
    r=NN.new('ShaderNodeValToRGB'); e=r.color_ramp.elements
    while len(e)<len(stops): e.new(.5)
    for i,(p,c) in enumerate(stops): e[i].position=p; e[i].color=(*c,1)
    LL.new(src,r.inputs[0]); return r
a=ramp(noise(1.7).outputs[0],[(.40,(.0008,.0012,.004)),(.58,(.003,.007,.026)),(.70,(.007,.028,.07)),(.85,(.03,.10,.18))])
b=ramp(noise(2.6,7,1.2).outputs[0],[(.50,(0,0,0)),(.68,(.016,.006,.045)),(.84,(.07,.028,.16))])
v=N.new('ShaderNodeTexVoronoi'); v.inputs['Scale'].default_value=150; L.new(tc.outputs['Generated'],v.inputs['Vector'])
st=ramp(v.outputs['Distance'],[(0,(9,10,12)),(.03,(1.6,1.9,2.6)),(.05,(0,0,0))])
def add(x,y):
    m=N.new('ShaderNodeMixRGB'); m.blend_type='ADD'; m.inputs[0].default_value=1; L.new(x,m.inputs[1]); L.new(y,m.inputs[2]); return m
sn=ramp(noise(26,2,0).outputs[0],[(.42,(0,0,0)),(.68,(1,1,1))])
sm=N.new('ShaderNodeMixRGB'); sm.blend_type='MULTIPLY'; sm.inputs[0].default_value=1; L.new(st.outputs[0],sm.inputs[1]); L.new(sn.outputs[0],sm.inputs[2])
L.new(add(add(a.outputs[0],b.outputs[0]).outputs[0],sm.outputs[0]).outputs[0],bg.inputs[0]); bg.inputs[1].default_value=1.0
out=N.get('World Output') or N.new('ShaderNodeOutputWorld'); L.new(bg.outputs[0],out.inputs[0])
# --- monoliths
DD=MODE.startswith('desert'); SH=Q['shape'] if DD else 'pillar'
OBJ=[]
def prism(b,t,z0,z1,off=(0,0),name='mono',tip=None,tilt=0):
    n_=len(b); V=[(x+off[0],y+off[1],z0) for x,y in b]+[(x+off[0]+tilt*(z1-z0),y+off[1],z1) for x,y in t]
    F=[(i,(i+1)%n_,(i+1)%n_+n_,i+n_) for i in range(n_)]+[tuple(range(n_-1,-1,-1))]
    if tip is None: F.append(tuple(range(n_,2*n_)))
    else:
        V.append((sum(x for x,_ in t)/n_+off[0],sum(y for _,y in t)/n_+off[1],tip)); F+=[(i+n_,(i+1)%n_+n_,2*n_) for i in range(n_)]
    me=bpy.data.meshes.new(name); me.from_pydata(V,[],F); me.update(); o=bpy.data.objects.new(name,me); sc.collection.objects.link(o)
    bv=o.modifiers.new('b','BEVEL'); bv.width=.018; bv.segments=2; OBJ.append(o); return V
def rect(hw,hd,ang): 
    c_,s_=math.cos(math.radians(ang)),math.sin(math.radians(ang)); return [(x*c_-y*s_,x*s_+y*c_) for x,y in((-hw,-hd),(hw,-hd),(hw,hd),(-hw,hd))]
HGT=9.4
if SH=='pillar': V=prism(rect(1.02,.72,38),rect(.86,.60,38),-.6,HGT)
elif SH=='slab': V=prism(rect(1.75,.42,-22),rect(1.75,.42,-22),-.6,HGT)
elif SH=='twin':
    V=prism(rect(.95,.62,30),rect(.80,.52,30),-.6,HGT,tilt=.035); prism(rect(.62,.46,-28),rect(.50,.38,-28),-.6,6.1,off=(-3.0,2.6),tilt=-.05)
elif SH=='spire': V=prism(rect(1.0,1.0,40),rect(.62,.62,40),-.6,8.2,tip=9.9)
elif SH=='broken':
    V=prism(rect(1.05,.72,34),rect(1.0,.68,34),-.6,3.9); prism(rect(.99,.67,30),rect(.93,.62,30),4.35,6.7,off=(.12,0),tilt=.02); prism(rect(.92,.61,40),rect(.86,.57,40),7.2,9.6,off=(-.16,.05),tilt=-.02)
    HGT=3.9
elif SH=='gate':
    V=prism(rect(.78,.62,24),rect(.70,.56,24),-.6,HGT); prism(rect(.78,.62,24),rect(.70,.56,24),-.6,HGT,off=(4.6,2.0)); 
elif SH=='letters':
    LET=[prism(rect(.86,.34,a_),rect(.80,.31,a_),-.6,h_,off=(x_,y_)) for a_,h_,x_,y_ in ((-14,5.6,-5.4,1.2),(-20,7.2,-2.7,.4),(0,8.8,0,0),(6,7.2,2.7,.4),(12,5.6,5.4,1.2))]
    V=LET[0]
elif SH=='pyramid':
    def sq(q_,ang=28): return rect(q_,q_,ang)
    prism(sq(5.2),sq(4.6),-.8,1.0); prism(sq(4.3),sq(3.7),1.0,2.4); V=prism(sq(3.4),sq(2.6),2.4,4.2); HGT=4.2
    prism(sq(2.1,34),sq(.02,34),5.3,8.6)
elif SH=='float':
    V=prism(rect(1.15,.62,34),rect(1.15,.62,34),2.1,9.8); HGT=9.8
    random.seed(4)
    for i_ in range(16):
        q_=.09+.22*random.random(); x_,y_,z_=(random.uniform(-2.6,2.6),random.uniform(-1.6,1.6),random.uniform(.3,2.0)); prism(rect(q_,q_*.7,random.uniform(0,90)),rect(q_*.8,q_*.6,random.uniform(0,90)),z_,z_+q_*1.6,off=(x_,y_))
elif SH=='ring':
    bpy.ops.mesh.primitive_torus_add(major_radius=4.3,minor_radius=.42,major_segments=160,minor_segments=4,location=(0,1.2,4.7),rotation=(math.radians(90),0,math.radians(14))); o=bpy.context.object; OBJ.append(o)
    bv=o.modifiers.new('b','BEVEL'); bv.width=.02; bv.segments=2
    V=prism(rect(2.3,.55,14),rect(2.1,.45,14),-.6,1.5,off=(.0,-.5)); HGT=1.5
elif SH=='months':
    V=prism(rect(.80,.40,30),rect(.72,.36,30),-.6,8.6); HGT=8.6
    for i_ in range(1,12): prism(rect(.62,.34,30),rect(.55,.30,30),-.6,7.2-.32*i_,off=(.9+2.05*i_,.9+.95*i_))
m,N2,L2=mat('metal'); p=N2['Principled BSDF']; p.inputs['Metallic'].default_value=1; p.inputs['Base Color'].default_value=(*Q['metal'],1) if DD else (.62,.66,.74,1)
t=N2.new('ShaderNodeTexCoord'); mp=N2.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value=(34,34,.5); L2.new(t.outputs['Object'],mp.inputs[0])
n=N2.new('ShaderNodeTexNoise'); n.inputs['Scale'].default_value=6; n.inputs['Detail'].default_value=9; L2.new(mp.outputs[0],n.inputs['Vector'])
rr=ramp(n.outputs[0],[(.3,(Q['rough'][0],)*3),(.7,(Q['rough'][1],)*3)] if DD else [(.3,(.13,)*3),(.7,(.24,)*3)],N2,L2); L2.new(rr.outputs[0],p.inputs['Roughness'])
n2=N2.new('ShaderNodeTexNoise'); n2.inputs['Scale'].default_value=1.1; n2.inputs['Detail'].default_value=8; L2.new(t.outputs['Object'],n2.inputs['Vector'])
bu=N2.new('ShaderNodeBump'); bu.inputs['Strength'].default_value=.05; bu.inputs['Distance'].default_value=.25; L2.new(n2.outputs[0],bu.inputs['Height'])
bu2=N2.new('ShaderNodeBump'); bu2.inputs['Strength'].default_value=.018; bu2.inputs['Distance'].default_value=.02; L2.new(n.outputs[0],bu2.inputs['Height']); L2.new(bu.outputs[0],bu2.inputs['Normal']); L2.new(bu2.outputs[0],p.inputs['Normal'])
for o in OBJ: o.data.materials.append(m)
if MODE=='empty':
    for o in OBJ: o.hide_render=True
# --- ground: broken dark rock with light in its cracks near the base
bpy.ops.mesh.primitive_grid_add(x_subdivisions=1100,y_subdivisions=1100,size=64,location=(0,14,0)); bpy.ops.object.shade_smooth(); g=bpy.context.object
def tex(name,typ,size,**k):
    x=bpy.data.textures.new(name,typ); x.noise_scale=size
    for a_,b_ in k.items(): setattr(x,a_,b_)
    return x
for nm,ty,sz,st_,k in ((('big','CLOUDS',9,2.4,{'noise_depth':1}),('mid','CLOUDS',3.2,.35,{'noise_depth':2})) if MODE.startswith('desert') else (('big','CLOUDS',5,1.2,{'noise_depth':3}),('mid','MUSGRAVE' if False else 'CLOUDS',1.3,.55,{'noise_depth':5}),('fine','CLOUDS',.25,.10,{'noise_depth':4}))):
    d=g.modifiers.new(nm,'DISPLACE'); d.texture=tex(nm,ty,sz,**k); d.strength=st_; d.mid_level=.55; d.texture_coords='GLOBAL'
m,N2,L2=mat('rock'); p=N2['Principled BSDF']; p.inputs['Base Color'].default_value=(.012,.015,.022,1); p.inputs['Roughness'].default_value=.55
t=N2.new('ShaderNodeTexCoord'); ge=N2.new('ShaderNodeNewGeometry')
vo=N2.new('ShaderNodeTexVoronoi'); vo.feature='DISTANCE_TO_EDGE'; vo.inputs['Scale'].default_value=.42
nn=N2.new('ShaderNodeTexNoise'); nn.inputs['Scale'].default_value=.9; nn.inputs['Detail'].default_value=6; L2.new(ge.outputs['Position'],nn.inputs['Vector'])
mx=N2.new('ShaderNodeMixRGB'); mx.blend_type='ADD'; mx.inputs[0].default_value=.9; L2.new(ge.outputs['Position'],mx.inputs[1]); L2.new(nn.outputs[1],mx.inputs[2]); L2.new(mx.outputs[0],vo.inputs['Vector'])
cr=ramp(vo.outputs['Distance'],[(0,(1,1,1)),(.005,(.45,.45,.45)),(.015,(0,0,0))],N2,L2)
le=N2.new('ShaderNodeVectorMath'); le.operation='LENGTH'; L2.new(ge.outputs['Position'],le.inputs[0])
fo=N2.new('ShaderNodeMapRange'); fo.inputs['From Min'].default_value=1; fo.inputs['From Max'].default_value=6.5; fo.inputs['To Min'].default_value=1; fo.inputs['To Max'].default_value=0; L2.new(le.outputs['Value'],fo.inputs[0])
mu=N2.new('ShaderNodeMath'); mu.operation='MULTIPLY'; L2.new(cr.outputs[0],mu.inputs[0]); L2.new(fo.outputs[0],mu.inputs[1])
mu2=N2.new('ShaderNodeMath'); mu2.operation='MULTIPLY'; mu2.inputs[1].default_value=0 if MODE!='full' else 7; L2.new(mu.outputs[0],mu2.inputs[0])
p.inputs['Emission Color'].default_value=(.10,.75,1,1); L2.new(mu2.outputs[0],p.inputs['Emission Strength'])
bb=N2.new('ShaderNodeBump'); bb.inputs['Strength'].default_value=.6; fn=N2.new('ShaderNodeTexNoise'); fn.inputs['Scale'].default_value=7; fn.inputs['Detail'].default_value=8; L2.new(ge.outputs['Position'],fn.inputs['Vector']); L2.new(fn.outputs[0],bb.inputs['Height']); L2.new(bb.outputs[0],p.inputs['Normal'])
if MODE.startswith('desert'):
    p.inputs['Base Color'].default_value=(*Q['sand'],1); p.inputs['Roughness'].default_value=.85
    wa=N2.new('ShaderNodeTexWave'); wa.inputs['Scale'].default_value=1.7; wa.inputs['Distortion'].default_value=7; wa.inputs['Detail'].default_value=3; wa.inputs['Detail Scale'].default_value=.7
    rm=N2.new('ShaderNodeMapping'); rm.inputs['Rotation'].default_value=(0,0,1.1); L2.new(ge.outputs['Position'],rm.inputs[0]); L2.new(rm.outputs[0],wa.inputs['Vector']); L2.new(wa.outputs[1],bb.inputs['Height']); bb.inputs['Strength'].default_value=.35; bb.inputs['Distance'].default_value=.12
g.data.materials.append(m)
if DD and Q.get('water'):
    bpy.ops.mesh.primitive_plane_add(size=90,location=(0,18,.02)); o=bpy.context.object; wm,N3,L3=mat('water'); p3=N3['Principled BSDF']
    p3.inputs['Base Color'].default_value=(.012,.018,.035,1); p3.inputs['Roughness'].default_value=.03; p3.inputs['Metallic'].default_value=.6
    g3=N3.new('ShaderNodeNewGeometry'); n3=N3.new('ShaderNodeTexNoise'); n3.inputs['Scale'].default_value=1.4; n3.inputs['Detail'].default_value=3; b3=N3.new('ShaderNodeBump'); b3.inputs['Strength'].default_value=.05; b3.inputs['Distance'].default_value=.05
    L3.new(g3.outputs['Position'],n3.inputs['Vector']); L3.new(n3.outputs[0],b3.inputs['Height']); L3.new(b3.outputs[0],p3.inputs['Normal']); o.data.materials.append(wm)
WATER=bpy.context.object if DD and Q.get('water') else None
# distant ridges
def ridge(y,h,seed,x0=0):
    bpy.ops.mesh.primitive_grid_add(x_subdivisions=600,y_subdivisions=120,size=1,location=(0,0,0)); o=bpy.context.object
    from mathutils import noise as no
    for q in o.data.vertices:
        X=q.co.x*130; Y=q.co.y*22
        prof=max(0,1-abs(q.co.y)*2)
        n_=no.ridged_multi_fractal(Vector((X*.055+seed,Y*.09,seed)),1.0,2.1,7,1.0,2.0)
        side=.35+.65*min(1,abs(X)/26)
        q.co=Vector((X,y+Y,-1.2+prof**.8*h*side*max(0,n_)*.62))
    o.data.materials.append(m); bpy.ops.object.shade_smooth()
k_=(list(SC).index(NAME)*7.3 if DD else 0); ridge(46,6.2,3.1+k_); ridge(72,12,8.7+k_)
# planet, lit from its upper left
bpy.ops.mesh.primitive_uv_sphere_add(segments=128,ring_count=64,radius=Q['planet'][3] if DD else 30,location=(Q['planet'][:3] if DD else (74,170,62))); o=bpy.context.object; bpy.ops.object.shade_smooth()
m,N2,L2=mat('planet'); p=N2['Principled BSDF']; p.inputs['Roughness'].default_value=.9
t=N2.new('ShaderNodeTexCoord'); mp=N2.new('ShaderNodeMapping'); mp.inputs['Scale'].default_value=(.6,.6,3); mp.inputs['Rotation'].default_value=(.4,.3,0); L2.new(t.outputs['Generated'],mp.inputs[0]); n=N2.new('ShaderNodeTexNoise'); n.inputs['Scale'].default_value=2.4; n.inputs['Detail'].default_value=9; n.inputs['Distortion'].default_value=.8; L2.new(mp.outputs[0],n.inputs['Vector'])
L2.new(ramp(n.outputs[0],[(.3,(.03,.04,.10)),(.5,(.09,.10,.22)),(.7,(.26,.26,.44))],N2,L2).outputs[0],p.inputs['Base Color']); o.data.materials.append(m)
if DD and Q.get('rings'):
    px,py,pz,pr=Q['planet']; bpy.ops.mesh.primitive_torus_add(major_radius=pr*1.75,minor_radius=pr*.30,major_segments=200,minor_segments=24,location=(px,py,pz),rotation=(math.radians(74),math.radians(18),0)); o=bpy.context.object; o.scale=(1,1,.012); o.data.materials.append(m); bpy.ops.object.shade_smooth()
if DD and SH=='float':
    l=bpy.data.lights.new('p','POINT'); l.energy=520; l.color=(.15,.9,.9); l.shadow_soft_size=.8; o=bpy.data.objects.new('p',l); o.location=(0,-.4,1.3); sc.collection.objects.link(o)
# --- light
def area(loc,to,size,power,col,sy=None):
    l=bpy.data.lights.new('a','AREA'); l.energy=power; l.color=col; l.size=size
    if sy: l.shape='RECTANGLE'; l.size_y=sy
    o=bpy.data.objects.new('a',l); o.location=loc; o.rotation_euler=(Vector(to)-Vector(loc)).to_track_quat('-Z','Y').to_euler(); sc.collection.objects.link(o); o.visible_camera=False; return o
# what each face mirrors: a stack of cards, bright to dark, as on polished steel
D=MODE.startswith('desert')
for z,hh,pw,col in ((2.2,2.6,240,(.45,.75,1)),(5.6,2.4,900,(.95,.97,1)),(9.4,3.4,420,(.75,.85,1)),(15,5,170,(.55,.45,1))):
    area((15,-3.7,z),(0,0,z*.62),4.2,pw*.25,col,hh)
for z,hh,pw,col in ((2.0,2.4,200,(.15,.8,1)),(6.5,3.0,430,(.25,.7,1)),(13,5,170,(.45,.35,1))):
    area((-15,3.7,z),(0,0,z*.62),3.6,pw*.42,col,hh)
area((-9,-8,6),(0,2,0),3,420,(.35,.85,1)); area((11,-6,5),(3,2,0),3,520,(.55,.32,1))
s=bpy.data.lights.new('s','SUN'); s.energy=3; s.color=(.80,.88,1); s.angle=.02; o=bpy.data.objects.new('s',s); o.rotation_euler=(math.radians(80),math.radians(-68),math.radians(-10)); sc.collection.objects.link(o)
if MODE=='full':
    l=bpy.data.lights.new('p','POINT'); l.energy=170; l.color=(.15,.8,1); l.shadow_soft_size=.6; o=bpy.data.objects.new('p',l); o.location=(-.2,-1.9,.55); sc.collection.objects.link(o)
# --- camera, low, looking up
c=bpy.data.cameras.new('c'); c.lens=18.6; c.shift_y=-.062; co=bpy.data.objects.new('c',c); sc.collection.objects.link(co); sc.camera=co
co.location=(0,-14.6,1.35); co.rotation_euler=(Vector((0,0,4.3))-co.location).to_track_quat('-Z','Y').to_euler()
if D:
    s_=bpy.data.objects['s'].data; s_.energy=Q['se']; s_.color=Q['sun']; bpy.data.objects['s'].rotation_euler=(math.radians(74),math.radians(-52),0)
    ink,N2,L2=mat('ink'); p=N2['Principled BSDF']; p.inputs['Base Color'].default_value=(.01,.012,.02,1); p.inputs['Emission Color'].default_value=(.15,.8,1,1); p.inputs['Emission Strength'].default_value=Q.get('ink',1.3)
    from mathutils import Matrix
    def cut(V,words,size=None,at=None):
        cu=bpy.data.curves.new('t','FONT'); cu.body=words; cu.align_x='CENTER'; cu.extrude=.006; cu.space_character=1.2
        cu.offset=0; cu.font=bpy.data.fonts.load('MontB.ttf')
        to=bpy.data.objects.new('t',cu); sc.collection.objects.link(to)
        A,B,Cc,Dd=[Vector(V[i_]) for i_ in (0,1,5,4)]
        f=at if at is not None else (1.62+.6)/(HGT+.6); a_=A.lerp(Dd,f); b_=B.lerp(Cc,f); cu.size=size or min(.62,.35*(b_-a_).length/1.95); ex=(b_-a_).normalized(); up=((Dd+Cc)/2-(A+B)/2).normalized(); nz=ex.cross(up).normalized(); ey=nz.cross(ex)
        M=Matrix((ex,ey,nz)).transposed().to_4x4(); M.translation=(a_+b_)/2+nz*.012-(ey*cu.size*.36 if at is not None else ey*0); to.matrix_world=M
        cu.materials.append(ink)
    if SH=='letters':
        for V_,l_ in zip(LET,'TRACE'): cut(V_,l_,1.0,(2.6+.6)/(max(z for _,_,z in V_)+.6))
    else: cut(V,sys.argv[6],Q.get('size'),Q.get('at'))
    co.location=Q['cam']; co.rotation_euler=(Vector(Q['look'])-co.location).to_track_quat('-Z','Y').to_euler(); c.lens=Q['lens']; c.shift_y=0
if D and Q['seam']:
    m,N2,L2=mat('seam'); p=N2['Principled BSDF']; p.inputs['Emission Color'].default_value=(.12,.8,1,1); p.inputs['Emission Strength'].default_value=7
    A_,B_=Vector(V[0]),Vector(V[4]); 
    cu2=bpy.data.curves.new('s','CURVE'); cu2.dimensions='3D'; cu2.bevel_depth=.018; sp=cu2.splines.new('POLY'); sp.points.add(1); sp.points[0].co=(*A_,1); sp.points[1].co=(*B_,1); o=bpy.data.objects.new('s',cu2); sc.collection.objects.link(o); cu2.materials.append(m)
if WATER: # it mirrors the world, not the lamps
    dry=bpy.data.collections.new('dry')
    for o in sc.collection.objects:
        if o.type in('MESH','FONT') and o is not WATER: dry.objects.link(o)
    for o in sc.collection.objects:
        if o.type=='LIGHT' and o.data.type=='AREA': o.light_linking.receiver_collection=dry
bpy.context.view_layer.update()
from bpy_extras.object_utils import world_to_camera_view as wv
pts=[tuple(wv(sc,co,Vector(v))) for v in V]; json.dump([[p_[0],1-p_[1]] for p_ in pts],open('pts.json','w'))
bpy.ops.render.render(write_still=True)
