"""Generates the layered theme-able avatar assets from avatar_base.webp / avatar_clothes_mask.webp.
Run:  python3 gen_assets.py <drawable-nodpi dir>   (writes next to the inputs)"""
import sys, numpy as np, cv2
from PIL import Image
from scipy import ndimage as ndi

D = sys.argv[1].rstrip('/') + '/'
base = np.array(Image.open(D + 'avatar_base.webp').convert('RGBA')).astype(np.float32) / 255
m0 = np.array(Image.open(D + 'avatar_clothes_mask.webp').convert('RGBA'))[..., 3].astype(np.float32) / 255
rgb, al = base[..., :3], base[..., 3]
H_, W_ = al.shape
mx, mn = rgb.max(2), rgb.min(2)
S = np.where(mx > 1e-5, (mx - mn) / np.maximum(mx, 1e-5), 0)
r, g, b = rgb[..., 0], rgb[..., 1], rgb[..., 2]
dd = np.maximum(mx - mn, 1e-6)
Hh = np.where(mx == r, ((g - b) / dd) % 6, np.where(mx == g, (b - r) / dd + 2, (r - g) / dd + 4)) * 60

def ss(x, a, bb):
    u = np.clip((x - a) / (bb - a), 0, 1); return u * u * (3 - 2 * u)

# ---------------------------------------------------------------- neon (cyan/blue = A, violet/magenta = B)
inten = ss(mx, 0.30, 0.72) * ss(S, 0.28, 0.62) * (al > 0.3)
gateA = ss(Hh, 165, 185) * (1 - ss(Hh, 255, 272))
gateB = ss(Hh, 255, 272) * (1 - ss(Hh, 322, 342))
nA, nB = inten * gateA, inten * gateB
# bright white-ish cores inside a neon strip (low saturation) belong to the strip too
core_seed = ((nA + nB) > 0.6)
near = ndi.binary_dilation(core_seed, iterations=3)
core = near & (mx > 0.82) & (S <= 0.62) & (al > 0.3)
nA = np.maximum(nA, core * (gateA > 0.5))
nB = np.maximum(nB, core * (gateA <= 0.5) * (gateB > 0.5))
nA = np.where(core & (gateA + gateB < 0.5), 1.0, nA)   # pure-white headphone ring etc. -> primary neon
nA = np.clip(cv2.GaussianBlur(nA, (0, 0), 0.7), 0, 1) ** 0.85
nB = np.clip(cv2.GaussianBlur(nB, (0, 0), 0.7), 0, 1) ** 0.85
n_all = np.clip(nA + nB, 0, 1)
white = np.clip(mn / np.maximum(mx, 1e-5) * 1.35, 0, 1)   # 0 = saturated colour, 1 = white core
white = np.clip(cv2.GaussianBlur(white.astype(np.float32), (0, 0), 0.8), 0, 1)

# ---------------------------------------------------------------- neon-free base (inpaint neon with surrounding dark art)
nh = np.clip(n_all * 1.8, 0, 1)
wgt = (1 - nh) * al
est = np.zeros_like(rgb)
for sig in (4, 12):
    num = cv2.GaussianBlur(rgb * wgt[..., None], (0, 0), sig)
    den = cv2.GaussianBlur(wgt, (0, 0), sig)[..., None]
    e = num / np.maximum(den, 1e-4)
    ok = (den > 0.08)
    est = np.where((np.linalg.norm(est, axis=2, keepdims=True) == 0) & ok, e, est)
est = np.where(np.linalg.norm(est, axis=2, keepdims=True) == 0, rgb, est)
# keep the glow's brightness structure faintly so the strip still looks "inset" in the cloth
clean_rgb = rgb * (1 - nh[..., None]) + est * nh[..., None]
clean = np.dstack([clean_rgb, al])

# ---------------------------------------------------------------- garment mask
skin = (((Hh <= 48) | (Hh >= 335)) & (mx > 0.42) & (S > 0.06)) | (((Hh >= 285) | (Hh <= 48)) & (mx > 0.26) & (S > 0.06) & (S < 0.58) & (r >= b * 0.95) & (g < r))
skin = ndi.binary_dilation(skin, iterations=2)
poly = np.zeros((H_, W_), np.uint8)
# right sleeve / cuff / hood region that the original mask missed (hand skin is removed by the skin rule)
pts = np.array([[398, 548], [450, 530], [497, 521], [545, 521], [586, 500], [592, 482], [640, 486], [702, 490],
                [735, 520], [792, 590], [810, 650], [810, 768], [398, 768]], np.int32)
cv2.fillPoly(poly, [pts], 255)
gm = np.maximum(m0, poly.astype(np.float32) / 255)
gm = gm * (~skin)
gm = np.clip(cv2.GaussianBlur(gm.astype(np.float32), (0, 0), 1.1), 0, 1)
gm = np.minimum(gm, al)
# small speckle clean-up
gm = np.where(gm < 0.04, 0, gm)

# ---------------------------------------------------------------- garment shading map (normalised luminance of the clean art)
lum = 0.299 * clean_rgb[..., 0] + 0.587 * clean_rgb[..., 1] + 0.114 * clean_rgb[..., 2]
sel = gm > 0.5
lo, hi = np.percentile(lum[sel], [3, 99.2])
shade = np.clip((lum - lo) / (hi - lo), 0, 1) ** 0.55
shade = cv2.GaussianBlur(shade.astype(np.float32), (0, 0), 0.5)

def save(arr_rgb, alpha, name):
    out = np.dstack([arr_rgb, alpha]); out = (np.clip(out, 0, 1) * 255 + 0.5).astype(np.uint8)
    Image.fromarray(out, 'RGBA').save(D + name, 'WEBP', lossless=True, quality=100, method=6)

save(clean_rgb, al, 'avatar_base_clean.webp')
save(np.dstack([shade] * 3), gm, 'avatar_garment.webp')
save(np.dstack([white] * 3), nA, 'avatar_neon_a.webp')
save(np.dstack([white] * 3), nB, 'avatar_neon_b.webp')
print('done; neonA px', int((nA > .3).sum()), 'neonB px', int((nB > .3).sum()), 'garment px', int((gm > .5).sum()))
