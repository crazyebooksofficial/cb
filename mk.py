from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageChops
import math
W,H=1200,1800
A=(0x3D,0xFF,0x9E); B=(0x00,0xE0,0x7A)
f=lambda n,s: ImageFont.truetype('fonts/'+n,s)
im=Image.new('RGB',(W,H),(6,8,13)); d=ImageDraw.Draw(im)
for y in range(H):
    t=y/H
    d.line([(0,y),(W,y)],fill=(int(6+8*(1-t)),int(8+11*(1-t)),int(13+21*(1-t))))
g=Image.new('RGB',(W,H),(0,0,0)); gd=ImageDraw.Draw(g)
gd.ellipse([-360,-520,700,520],fill=A); gd.ellipse([420,900,1620,2100],fill=B)
g=g.filter(ImageFilter.GaussianBlur(260))
im=ImageChops.add(im,g.point(lambda v:int(v*0.20)))
d=ImageDraw.Draw(im)
for x in range(0,W,80): d.line([(x,0),(x,H)],fill=(255,255,255,7))
for y in range(0,H,80): d.line([(0,y),(W,y)],fill=(255,255,255,7))
