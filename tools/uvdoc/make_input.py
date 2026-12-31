#!/usr/bin/env python3
"""Deterministic synthetic network input (a ruled, gently shaded page) for the engine checks: OUT.f32."""
import sys

import numpy as np

rng = np.random.default_rng(7)
y, x = np.mgrid[0:712, 0:488]
page = 0.9 - 0.6 * (((y % 40) < 2) | ((x % 60) < 2)) - 0.1 * np.sin(x / 30.0) * np.cos(y / 45.0)
img = np.stack([page, page * 0.97, page * 0.93]).astype("<f4") + rng.normal(0, 0.02, (3, 712, 488)).astype("<f4")
img.clip(0, 1).astype("<f4").tofile(sys.argv[1])
