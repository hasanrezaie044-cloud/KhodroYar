// 7.1.0 — runs android/app/src/main/cpp/uvdoc.cpp on the build machine and compares it with reference.py.
//   host_check MODEL.kyuv INPUT.f32 REFERENCE.f32
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <fstream>
#include <iterator>
#include <vector>

#include "uvdoc.h"

static std::vector<float> readF32(const char *path) {
    std::ifstream f(path, std::ios::binary);
    std::vector<char> b((std::istreambuf_iterator<char>(f)), {});
    std::vector<float> v(b.size() / 4);
    std::copy(b.begin(), b.begin() + v.size() * 4, reinterpret_cast<char *>(v.data()));
    return v;
}

int main(int argc, char **argv) {
    if (argc < 4) return 2;
    kyuv::Net net;
    std::string err;
    if (!kyuv::load(argv[1], net, err)) { std::printf("load failed: %s\n", err.c_str()); return 1; }
    std::vector<float> x = readF32(argv[2]), ref = readF32(argv[3]);
    if (x.size() != 3u * kyuv::kInW * kyuv::kInH || ref.size() != 2u * kyuv::kGridW * kyuv::kGridH) { std::puts("bad sizes"); return 1; }
    std::vector<float> g(ref.size());
    auto t0 = std::chrono::steady_clock::now();
    if (!kyuv::run(net, x.data(), g.data(), 4)) { std::puts("run failed"); return 1; }
    double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
    double worst = 0;
    for (size_t i = 0; i < g.size(); ++i) worst = std::max(worst, static_cast<double>(std::fabs(g[i] - ref[i])));
    std::printf("C++ vs numpy reference: max |diff| = %.3g, %.0f ms\n", worst, ms);
    return worst < 1e-4 ? 0 : 1;
}
