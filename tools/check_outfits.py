#!/usr/bin/env python3
"""Validate Ultron outfit assets (avatar_outfit_01..16) against avatar_base.webp.

Usage: python3 -I tools/check_outfits.py [drawable-nodpi dir]
Checks: exact canvas size, RGBA, transparent corners/edges, no stray semi-opaque halo pixels,
silhouette alignment with the base (IoU of alpha masks), and face-region placement so the
eye/mouth layers (anchored at fixed pixels) still line up.
"""
import sys, glob, os
from PIL import Image
import numpy as np

d = sys.argv[1] if len(sys.argv) > 1 else "app/src/main/res/drawable-nodpi"
base = Image.open(os.path.join(d, "avatar_base.webp")).convert("RGBA")
W, H = base.size
ba = np.array(base)[:, :, 3] > 128
# face box used by the rig anchors (eyes ~y298-404, mouth ~y418-486, x ~330-585)
FACE = (330, 260, 585, 490)
bad = 0

def centroid(m):
    ys, xs = np.nonzero(m)
    return xs.mean(), ys.mean()

for i in range(1, 17):
    name = f"avatar_outfit_{i:02d}"
    files = glob.glob(os.path.join(d, name + ".*"))
    if not files:
        print(f"[ -- ] {name}: missing (falls back to base + tint)"); continue
    im = Image.open(files[0])
    errs, warns = [], []
    if im.size != (W, H): errs.append(f"size {im.size} != {(W, H)}")
    if im.mode != "RGBA": errs.append(f"mode {im.mode}, need RGBA")
    if not errs:
        a = np.array(im)[:, :, 3]
        if a[0, 0] or a[0, -1] or a[-1, 0]: errs.append("corners not transparent (background not removed)")
        if (a > 0).mean() > 0.9: errs.append("almost fully opaque - background not removed")
        m = a > 128
        iou = (m & ba).sum() / max(1, (m | ba).sum())
        if iou < 0.80: warns.append(f"silhouette IoU {iou:.2f} < 0.80 (pose/size differs from base)")
        dx, dy = np.subtract(centroid(m), centroid(ba))
        if abs(dx) > 12 or abs(dy) > 12: errs.append(f"centroid offset ({dx:.0f},{dy:.0f}) px - misaligned")
        x0, y0, x1, y1 = FACE
        if not m[y0:y1, x0:x1].mean() > 0.85: errs.append("face region not opaque where eyes/mouth are anchored")
        halo = ((a > 0) & (a < 40)).sum() / max(1, m.sum())
        if halo > 0.08: warns.append(f"faint halo pixels {halo:.1%} (clean edges)")
    status = "FAIL" if errs else ("WARN" if warns else " OK ")
    bad += bool(errs)
    print(f"[{status}] {os.path.basename(files[0])}: " + "; ".join(errs + warns))
sys.exit(1 if bad else 0)
