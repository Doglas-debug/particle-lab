"""把多张截图拼成一张对照图，减少来回看图的开销。"""
import sys
from PIL import Image

out = sys.argv[1]
paths = sys.argv[2:]
cols = len(paths)
scale = 1.0
if cols >= 3:
    scale = 0.5
ims = []
for p in paths:
    im = Image.open(p).convert("RGB")
    if scale != 1.0:
        im = im.resize((int(im.width * scale), int(im.height * scale)), Image.LANCZOS)
    ims.append(im)
w = sum(i.width for i in ims)
h = max(i.height for i in ims)
sheet = Image.new("RGB", (w, h), (0, 0, 0))
x = 0
for im in ims:
    sheet.paste(im, (x, 0))
    x += im.width
sheet.save(out)
print(out, sheet.width, sheet.height)