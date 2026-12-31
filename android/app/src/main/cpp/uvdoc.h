// 7.1.0 «صاف‌کن هوشمند» — a small, dependency-free CPU engine for the UVDoc page-unwarping network
// (Verhoeven et al., «UVDoc: Neural Grid-based Document Unwarping», SIGGRAPH Asia 2023; code and weights MIT,
// github.com/tanguymagne/UVDoc). Only the 2-D grid head is evaluated.
//
// The weights are NOT part of the APK: the user downloads one file (≈16 MB) on demand. The file is the official
// checkpoint with every BatchNorm folded into its convolution, the weights stored as IEEE fp16 and the biases as
// fp32 (format "KYUVDOC1", written by tools/uvdoc/export_uvdoc.py). fp16 changes the predicted grid by < 1e-4.
#pragma once

#include <atomic>
#include <cstdint>
#include <vector>

namespace kyuv {

constexpr int kInW = 488;   // model input width  (portrait page)
constexpr int kInH = 712;   // model input height
constexpr int kGridW = 31;  // output grid width
constexpr int kGridH = 45;  // output grid height

// No std::string / std::thread / exceptions: the library is built with -fno-exceptions -fno-rtti and links almost
// nothing from libc++ (each KB counts against the APK budget).
struct Conv {
    char name[16] = {};
    int out = 0, in = 0, k = 0;
    int outPadded = 0;           // `out` rounded up to the micro-kernel height
    std::vector<float> w;        // packed: [outPadded / MR][in * k * k][MR]
    std::vector<float> b;        // [outPadded]
};

struct Net {
    std::vector<Conv> layers;
    float prelu = 0.25f;
};

/** Reads a KYUVDOC1 file. Returns false with a reason in [err] (English, static string) on any mismatch. */
bool load(const char *path, Net &net, const char *&err);

/**
 * [rgb] = 3 × kInH × kInW planar floats in 0..1 (R plane, G plane, B plane). [grid] receives 2 × kGridH × kGridW:
 * plane 0 = x, plane 1 = y, both in [-1, 1] of the input picture (align_corners = true). [cancel] may be set from
 * another thread. Returns false when cancelled.
 */
bool run(const Net &net, const float *rgb, float *grid, int threads, const std::atomic<bool> *cancel = nullptr);

}  // namespace kyuv
