Offline page-unwarping model for KhodroYar's report scanner («صاف‌کن هوشمند», app 7.1.0+). Downloaded by the app only when the user presses the download button; verified by size and SHA-256 before use. Not executable code — weights only.

- File: `uvdoc-fp16-v1.kyuv` — 15,793,361 bytes
- SHA-256: `b5bbb21c3c670a84f29c3e0f94bd62fb86eb267455dab5baec12c972d983af10`
- Source: UVDoc (Verhoeven, Magne, Sorkine-Hornung, SIGGRAPH Asia 2023), https://github.com/tanguymagne/UVDoc — official checkpoint `model/best_model.pkl`, MIT License, Copyright (c) 2023 Tanguy MAGNE.
- Conversion: BatchNorm folded into each convolution, weights stored as fp16 (biases fp32), format KYUVDOC1 (`tools/uvdoc/export_uvdoc.py` in this repository). fp16 changes the predicted grid by < 1e-4.
