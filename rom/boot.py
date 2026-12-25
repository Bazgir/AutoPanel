# Boot animation: a ring that reads the same whichever way the tablet is held.
import math, os, zipfile
from PIL import Image, ImageDraw
S,N=240,24
z=zipfile.ZipFile('bootanimation.zip','w',zipfile.ZIP_STORED)
z.writestr('desc.txt',f'{S} {S} 24\np 0 0 part0\n')
for f in range(N):
    im=Image.new('RGB',(S*4,S*4),(0,0,0)); d=ImageDraw.Draw(im)
    b=(160,160,S*4-160,S*4-160)
    d.arc(b,0,360,(43,54,59),44)
    a=360*f/N; d.arc(b,a,a+80,(255,180,84),44)
    im=im.resize((S,S),Image.LANCZOS); im.save('/tmp/f.png'); z.write('/tmp/f.png',f'part0/{f:03d}.png')
z.close()
