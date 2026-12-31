from PIL import Image
import os
R='app/src/main/res/drawable-nodpi/'
for n in 'steel obsidian twin spire broken gate letters mirror pyramid float ring months'.split():
    p=f's_{n}.png'; real=os.path.exists(p); Image.open(p if real else 's_steel.png').convert('RGB').save(R+f'monolith_world_{n}.webp',quality=86,method=6); print(n,real,os.path.getsize(R+f'monolith_world_{n}.webp'))
