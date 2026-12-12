import io
import urllib.request

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

BASE = 'https://crazyebooksofficial.github.io/cb/'
POSTER = 'img/promo-sample.webp'
COVER = 'covers/p30d-cover.webp'
QUAD = [(268, 418), (806, 461), (801, 1112), (320, 1152)]
BADGE_BOX = (500, 330, 1010, 510)


def fetch(path):
    with urllib.request.urlopen(BASE + path, timeout=60) as r:
        return Image.open(io.BytesIO(r.read())).convert('RGB')


def homography(src, dst):
    A = []
    for (x, y), (u, v) in zip(src, dst):
        A.append([x, y, 1, 0, 0, 0, -u * x, -u * y, -u])
        A.append([0, 0, 0, x, y, 1, -v * x, -v * y, -v])
    _, _, V = np.linalg.svd(np.array(A, float))
    return V[-1].reshape(3, 3)


def badge_mask(poster):
    arr = np.asarray(poster).astype(np.int16)
    pure = (arr[:, :, 0] >= 245) & (arr[:, :, 1] >= 245) & (arr[:, :, 2] >= 245)
    m = np.zeros_like(pure)
    x0, y0, x1, y1 = BADGE_BOX
    m[y0:y1, x0:x1] = pure[y0:y1, x0:x1]
    d = Image.fromarray((m * 255).astype(np.uint8))
    d = d.filter(ImageFilter.MaxFilter(9)).filter(ImageFilter.GaussianBlur(1))
    return np.asarray(d).astype(np.float32) / 255.0


poster = fetch(POSTER)
cov = fetch(COVER)
W, H = poster.size
cw, ch = cov.size

Hm = homography([(0, 0), (cw, 0), (cw, ch), (0, ch)], QUAD)
Hinv = np.linalg.inv(Hm)
yy, xx = np.mgrid[0:H, 0:W]
q = Hinv @ np.stack([xx.ravel(), yy.ravel(), np.ones(H * W)])
u = (q[0] / q[2]).reshape(H, W)
v = (q[1] / q[2]).reshape(H, W)
inside = (u >= 0) & (u < cw) & (v >= 0) & (v < ch)

carr = np.asarray(cov)
ui = np.clip(u.astype(int), 0, cw - 1)
vi = np.clip(v.astype(int), 0, ch - 1)
warped = carr[vi, ui]

radius = int(cw * 0.045)
mask = Image.new('L', (cw, ch), 0)
ImageDraw.Draw(mask).rounded_rectangle([0, 0, cw - 1, ch - 1], radius=radius, fill=255)
marr = np.asarray(mask.filter(ImageFilter.GaussianBlur(1.2))).astype(np.float32) / 255.0
alpha = np.where(inside, marr[vi, ui], 0.0)
alpha = alpha * (1.0 - badge_mask(poster))

orig = np.asarray(poster).astype(np.float32)
a3 = alpha[:, :, None]
out = orig * (1 - a3) + warped.astype(np.float32) * a3
res = Image.fromarray(out.clip(0, 255).astype(np.uint8))
res.save('img/promo-sample.webp', 'WEBP', quality=90, method=6)
print('wrote img/promo-sample.webp', res.size, 'replaced px', int(alpha.sum()))
