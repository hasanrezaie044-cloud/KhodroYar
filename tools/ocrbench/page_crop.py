"""Prototype of a dependency-free page-boundary detector that can be ported 1:1 to Kotlin
(Android has no OpenCV here; android.graphics.Matrix.setPolyToPoly does the 4-point warp).

Algorithm (all on a <=800 px preview):
  1. luminance + chroma; paper = bright AND low-chroma, threshold by Otsu on luminance,
  2. largest 4-connected paper component (flood fill),
  3. corners = extreme points of x+y and x-y over the component,
  4. sanity: area >= 25 % of frame, convex quadrilateral, opposite sides within 35 %,
  5. warp the FULL-resolution image to the quadrilateral's own average side lengths.
It never upsamples and returns None (keep the original) when any check fails.
"""
import numpy as np
from PIL import Image


def otsu(values):
    hist = np.bincount(values.ravel(), minlength=256).astype(np.float64)
    total = hist.sum(); cum = np.cumsum(hist); mean = np.cumsum(hist * np.arange(256))
    best, thr = -1.0, 128
    for t in range(1, 255):
        w0, w1 = cum[t], total - cum[t]
        if w0 == 0 or w1 == 0:
            continue
        m0 = mean[t] / w0; m1 = (mean[-1] - mean[t]) / w1
        between = w0 * w1 * (m0 - m1) ** 2
        if between > best:
            best, thr = between, t
    return thr


def largest_component(mask):
    h, w = mask.shape
    label = np.zeros((h, w), np.int32); best_n, best_id, cur = 0, 0, 0
    for y0 in range(h):
        for x0 in range(w):
            if not mask[y0, x0] or label[y0, x0]:
                continue
            cur += 1; stack = [(y0, x0)]; label[y0, x0] = cur; n = 0
            while stack:
                y, x = stack.pop(); n += 1
                for yy, xx in ((y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)):
                    if 0 <= yy < h and 0 <= xx < w and mask[yy, xx] and not label[yy, xx]:
                        label[yy, xx] = cur; stack.append((yy, xx))
            if n > best_n:
                best_n, best_id = n, cur
    return label == best_id, best_n


def detect(img: Image.Image, preview=800):
    s = preview / max(img.size)
    small = img.convert("RGB").resize((max(1, round(img.width * s)), max(1, round(img.height * s))), Image.Resampling.BOX)
    a = np.asarray(small).astype(np.int32)
    lum = (a[..., 0] * 299 + a[..., 1] * 587 + a[..., 2] * 114) // 1000
    chroma = a.max(axis=2) - a.min(axis=2)
    paper = (lum > otsu(lum.astype(np.uint8))) & (chroma < 40)
    comp, n = largest_component(paper)
    h, w = comp.shape
    if n < 0.25 * h * w:
        return None
    ys, xs = np.nonzero(comp)
    pts = np.stack([xs, ys], 1).astype(np.float64)
    tl = pts[np.argmin(xs + ys)]; br = pts[np.argmax(xs + ys)]
    tr = pts[np.argmax(xs - ys)]; bl = pts[np.argmin(xs - ys)]
    quad = np.array([tl, tr, br, bl])
    # convexity: all cross products same sign
    cross = [np.cross(quad[(i + 1) % 4] - quad[i], quad[(i + 2) % 4] - quad[(i + 1) % 4]) for i in range(4)]
    if not (all(c > 0 for c in cross) or all(c < 0 for c in cross)):
        return None
    top, bottom = np.linalg.norm(tr - tl), np.linalg.norm(br - bl)
    left, right = np.linalg.norm(bl - tl), np.linalg.norm(br - tr)
    if min(top, bottom) < 0.65 * max(top, bottom) or min(left, right) < 0.65 * max(left, right):
        return None
    return quad / s  # full-resolution coordinates


def warp(img: Image.Image, quad):
    import cv2  # desktop stand-in for Matrix.setPolyToPoly + Canvas.drawBitmap(filter=true)
    tl, tr, br, bl = quad
    w = int(round((np.linalg.norm(tr - tl) + np.linalg.norm(br - bl)) / 2))
    h = int(round((np.linalg.norm(bl - tl) + np.linalg.norm(br - tr)) / 2))
    m = cv2.getPerspectiveTransform(quad.astype(np.float32), np.float32([[0, 0], [w, 0], [w, h], [0, h]]))
    out = cv2.warpPerspective(np.asarray(img.convert("RGB")), m, (w, h), flags=cv2.INTER_LINEAR, borderValue=(255, 255, 255))
    return Image.fromarray(out)
