#!/usr/bin/env python3
"""7.1.0 — the official PyTorch UVDoc (pinned source + checkpoint) vs reference.py on the same input.

    python3 torch_check.py UVDOC_SRC_DIR INPUT.f32 REFERENCE.f32
Passes when the fp16 KYUVDOC1 network matches the original fp32 network to < 5e-4 (grid units, [-1, 1]).
"""
import sys

import numpy as np
import torch

sys.path.insert(0, sys.argv[1])
from model import UVDocnet  # noqa: E402  (UVDoc's own network definition)

# As utils.load_model, but the checkpoint was saved from a GPU: map it to the CPU.
model = UVDocnet(num_filter=32, kernel_size=5)
ckpt = torch.load(f"{sys.argv[1]}/model/best_model.pkl", map_location="cpu", weights_only=False)
model.load_state_dict(ckpt["model_state"])
model.eval()
x = torch.from_numpy(np.fromfile(sys.argv[2], "<f4").reshape(1, 3, 712, 488))
with torch.no_grad():
    grid, _ = model(x)
ref = np.fromfile(sys.argv[3], "<f4").reshape(2, 45, 31)
diff = float(np.abs(grid[0].numpy() - ref).max())
print(f"PyTorch fp32 vs KYUVDOC1 fp16 reference: max |diff| = {diff:.3g}")
sys.exit(0 if diff < 5e-4 else 1)
