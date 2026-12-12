import io
import urllib.request

import numpy as np
from PIL import Image, ImageDraw, ImageFilter

BASE = 'https://crazyebooksofficial.github.io/cb/'
POSTER = 'img/promo-bilingual.webp'
LEFT_COVER = 'covers/motivational-hi-cover.webp'
RIGHT_COVER = 'covers/motivational-en-cover.webp'
# corners measured off the 1080x1350 poster (TL, TR, BR, BL)
LEFT_QUAD = [(101, 479), (492, 443), (467, 1025), (76, 1061)]
RIGHT_QUAD = [(528, 478), (974, 452), (948, 1085), (502, 1098)]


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


poster = fetch(POSTER)
W, H = poster.size
out = np.asarray(poster).astype(np.float32)

for path, quad in ((LEFT_COVER, LEFT_QUAD), (RIGHT_COVER, RIGHT_QUAD)):
    cov = fetch(path)
    cw, ch = cov.size
    Hm = homography([(0, 0), (cw, 0), (cw, ch), (0, ch)], quad)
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
    a3 = alpha[:, :, None]
    out = out * (1 - a3) + warped.astype(np.float32) * a3
    print(path, 'quad px', int(alpha.sum()))

res = Image.fromarray(out.clip(0, 255).astype(np.uint8))
res.save('img/promo-bilingual.webp', 'WEBP', quality=90, method=6)
print('wrote img/promo-bilingual.webp', res.size)
