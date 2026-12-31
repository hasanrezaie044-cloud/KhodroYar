// 7.1.0 — see uvdoc.h. Plain C++17: a register-blocked GEMM over on-the-fly im2col tiles, spread over a few threads.
// The compiler vectorises the 8×8 micro-kernel (NEON on ARM, SSE on x86); no intrinsics, no third-party code.
#include "uvdoc.h"

#include <pthread.h>

#include <algorithm>
#include <cmath>
#include <cstdio>
#include <cstring>

namespace kyuv {
namespace {

constexpr int MR = 8;   // output channels per micro-kernel
constexpr int NR = 8;   // output pixels per micro-kernel
constexpr int NT = 64;  // output pixels per im2col tile (multiple of NR)

struct Tensor {
    int c = 0, h = 0, w = 0;
    std::vector<float> d;
    Tensor() = default;
    Tensor(int c_, int h_, int w_) : c(c_), h(h_), w(w_), d(static_cast<size_t>(c_) * h_ * w_) {}
    float *plane(int i) { return d.data() + static_cast<size_t>(i) * h * w; }
    const float *plane(int i) const { return d.data() + static_cast<size_t>(i) * h * w; }
};

struct Spec { char name[16]; int out, in, k; };

Spec spec(const char *name, int out, int in, int k) {
    Spec s{};
    std::snprintf(s.name, sizeof(s.name), "%s", name);
    s.out = out; s.in = in; s.k = k;
    return s;
}

/** The layer sequence the file must contain, in execution order (mirrors model.py's UVDocnet(32, 5)). */
std::vector<Spec> expectedLayers() {
    std::vector<Spec> s;
    char n[16];
    s.push_back(spec("head0", 32, 3, 5));
    s.push_back(spec("head1", 32, 32, 5));
    const int widths[3] = {32, 64, 128};
    const int blocks[3] = {3, 4, 6};
    int in = 32;
    for (int l = 0; l < 3; ++l) {
        for (int b = 0; b < blocks[l]; ++b) {
            if (b == 0 && (l > 0 || in != widths[l])) {
                std::snprintf(n, sizeof(n), "l%db%dds", l + 1, b); s.push_back(spec(n, widths[l], in, 5));
            }
            std::snprintf(n, sizeof(n), "l%db%dc1", l + 1, b); s.push_back(spec(n, widths[l], b == 0 ? in : widths[l], 5));
            std::snprintf(n, sizeof(n), "l%db%dc2", l + 1, b); s.push_back(spec(n, widths[l], widths[l], 5));
        }
        in = widths[l];
    }
    const int depth[6] = {1, 1, 1, 3, 3, 3};
    for (int i = 0; i < 6; ++i)
        for (int j = 0; j < depth[i]; ++j) {
            std::snprintf(n, sizeof(n), "br%d_%d", i + 1, j); s.push_back(spec(n, 128, 128, 3));
        }
    s.push_back(spec("concat", 128, 768, 1));
    s.push_back(spec("out0", 32, 128, 5));
    s.push_back(spec("out1", 2, 32, 5));
    return s;
}

float halfToFloat(uint16_t h) {
    const uint32_t sign = (h & 0x8000u) << 16;
    uint32_t exp = (h >> 10) & 0x1Fu;
    uint32_t man = h & 0x3FFu;
    uint32_t bits;
    if (exp == 0) {
        if (man == 0) {
            bits = sign;
        } else {  // subnormal
            exp = 127 - 15 + 1;
            while ((man & 0x400u) == 0) { man <<= 1; --exp; }
            man &= 0x3FFu;
            bits = sign | (exp << 23) | (man << 13);
        }
    } else if (exp == 31) {
        bits = sign | 0x7F800000u | (man << 13);
    } else {
        bits = sign | ((exp + 127 - 15) << 23) | (man << 13);
    }
    float f;
    std::memcpy(&f, &bits, 4);
    return f;
}

struct Reader {
    FILE *f;
    bool ok = true;
    template <typename T> T get() { T v{}; if (std::fread(&v, sizeof(T), 1, f) != 1) ok = false; return v; }
    bool bytes(void *p, size_t n) { if (n && std::fread(p, 1, n, f) != n) ok = false; return ok; }
};

constexpr int kMaxThreads = 8;

/** Runs [work](tile, scratch) for tile = 0 until [tiles] on up to [threads] threads (plain pthreads). */
template <typename F> void parallel(int tiles, int threads, size_t scratchFloats, F work) {
    struct Shared { std::atomic<int> next{0}; int tiles; size_t scratch; F *work; };
    Shared shared;
    shared.tiles = tiles; shared.scratch = scratchFloats; shared.work = &work;
    auto body = [](void *arg) -> void * {
        auto *sh = static_cast<Shared *>(arg);
        std::vector<float> scratch(sh->scratch);
        for (int t; (t = sh->next.fetch_add(1)) < sh->tiles;) (*sh->work)(t, scratch.data());
        return nullptr;
    };
    const int n = std::max(1, std::min(std::min(threads, kMaxThreads), tiles));
    pthread_t pool[kMaxThreads];
    int started = 0;
    for (int i = 1; i < n; ++i)
        if (pthread_create(&pool[started], nullptr, body, &shared) == 0) ++started;  // fewer threads is fine
    body(&shared);
    for (int i = 0; i < started; ++i) pthread_join(pool[i], nullptr);
}

enum Act { NONE, RELU, PRELU };

/**
 * One 2-D convolution (zero or reflect padding, any stride/dilation) with optional residual add and activation:
 * y = act(conv(x) + bias + residual).
 */
Tensor conv(const Tensor &x, const Conv &L, int stride, int dil, int pad, bool reflect, Act act, float slope,
            int threads, const Tensor *residual = nullptr) {
    const int k = L.k;
    const int ho = (x.h + 2 * pad - dil * (k - 1) - 1) / stride + 1;
    const int wo = (x.w + 2 * pad - dil * (k - 1) - 1) / stride + 1;
    Tensor y(L.out, ho, wo);
    const int K = L.in * k * k;
    const int N = ho * wo;
    const int tiles = (N + NT - 1) / NT;
    const size_t planeIn = static_cast<size_t>(x.h) * x.w;
    const size_t planeOut = static_cast<size_t>(ho) * wo;

    parallel(tiles, threads, static_cast<size_t>(K) * NT, [&](int tile, float *col) {
        const int p0 = tile * NT;
        const int cnt = std::min(NT, N - p0);
        // ---- im2col, packed as [NT / NR][K][NR]
        for (int j = 0; j < NT; ++j) {
            float *dst = col + static_cast<size_t>(j / NR) * K * NR + (j % NR);
            if (j >= cnt) {
                for (int kk = 0; kk < K; ++kk) dst[static_cast<size_t>(kk) * NR] = 0.f;
                continue;
            }
            const int p = p0 + j;
            const int oy = p / wo, ox = p % wo;
            const int iy0 = oy * stride - pad, ix0 = ox * stride - pad;
            int row = 0;
            for (int c = 0; c < L.in; ++c) {
                const float *src = x.d.data() + c * planeIn;
                for (int ky = 0; ky < k; ++ky) {
                    int iy = iy0 + ky * dil;
                    bool rowOut = false;
                    if (iy < 0 || iy >= x.h) {
                        if (reflect) iy = iy < 0 ? -iy : 2 * x.h - 2 - iy; else rowOut = true;
                    }
                    for (int kx = 0; kx < k; ++kx, ++row) {
                        int ix = ix0 + kx * dil;
                        float v = 0.f;
                        if (!rowOut) {
                            if (ix < 0 || ix >= x.w) {
                                if (reflect) { ix = ix < 0 ? -ix : 2 * x.w - 2 - ix; v = src[iy * x.w + ix]; }
                            } else {
                                v = src[iy * x.w + ix];
                            }
                        }
                        dst[static_cast<size_t>(row) * NR] = v;
                    }
                }
            }
        }
        // ---- GEMM: [outPadded × K] · [K × NT]
        for (int ob = 0; ob < L.outPadded / MR; ++ob) {
            const float *wp = L.w.data() + static_cast<size_t>(ob) * K * MR;
            for (int nb = 0; nb < NT / NR; ++nb) {
                const int n0 = nb * NR;
                if (n0 >= cnt) break;
                const float *cp = col + static_cast<size_t>(nb) * K * NR;
                float acc[MR][NR];
                for (int i = 0; i < MR; ++i)
                    for (int j = 0; j < NR; ++j) acc[i][j] = 0.f;
                for (int kk = 0; kk < K; ++kk) {
                    const float *wv = wp + static_cast<size_t>(kk) * MR;
                    const float *xv = cp + static_cast<size_t>(kk) * NR;
                    for (int i = 0; i < MR; ++i) {
                        const float wi = wv[i];
                        for (int j = 0; j < NR; ++j) acc[i][j] += wi * xv[j];
                    }
                }
                for (int i = 0; i < MR; ++i) {
                    const int o = ob * MR + i;
                    if (o >= L.out) break;
                    float *out = y.d.data() + o * planeOut + p0 + n0;
                    const float *res = residual ? residual->d.data() + o * planeOut + p0 + n0 : nullptr;
                    const int m = std::min(NR, cnt - n0);
                    for (int j = 0; j < m; ++j) {
                        float v = acc[i][j] + L.b[o];
                        if (res) v += res[j];
                        if (act == RELU) v = v > 0.f ? v : 0.f;
                        else if (act == PRELU) v = v > 0.f ? v : slope * v;
                        out[j] = v;
                    }
                }
            }
        }
    });
    return y;
}

}  // namespace

bool load(const char *path, Net &net, const char *&err) {
    FILE *f = std::fopen(path, "rb");
    if (!f) { err = "cannot open model file"; return false; }
    Reader r{f};
    char magic[8];
    r.bytes(magic, 8);
    if (!r.ok || std::memcmp(magic, "KYUVDOC1", 8) != 0) { std::fclose(f); err = "not a KYUVDOC1 file"; return false; }
    const uint32_t count = r.get<uint32_t>();
    net.prelu = r.get<float>();
    const std::vector<Spec> spec = expectedLayers();
    if (!r.ok || count != spec.size()) { std::fclose(f); err = "unexpected layer count"; return false; }
    net.layers.clear();
    net.layers.reserve(count);
    std::vector<uint16_t> half;
    for (uint32_t i = 0; i < count; ++i) {
        const Spec &e = spec[i];
        const uint8_t nameLen = r.get<uint8_t>();
        char name[16] = {};
        if (nameLen >= sizeof(name)) r.ok = false; else r.bytes(name, nameLen);
        const uint32_t o = r.get<uint32_t>(), c = r.get<uint32_t>(), kh = r.get<uint32_t>(), kw = r.get<uint32_t>();
        if (!r.ok || std::strcmp(name, e.name) != 0 || static_cast<int>(o) != e.out || static_cast<int>(c) != e.in ||
            static_cast<int>(kh) != e.k || kw != kh) {
            std::fclose(f);
            err = "a layer does not match the UVDoc network";
            return false;
        }
        Conv L;
        std::memcpy(L.name, name, sizeof(name)); L.out = e.out; L.in = e.in; L.k = e.k;
        L.outPadded = (e.out + MR - 1) / MR * MR;
        const int K = e.in * e.k * e.k;
        half.resize(static_cast<size_t>(e.out) * K);
        r.bytes(half.data(), half.size() * 2);
        L.w.assign(static_cast<size_t>(L.outPadded) * K, 0.f);
        for (int oc = 0; oc < e.out; ++oc)
            for (int kk = 0; kk < K; ++kk)
                L.w[(static_cast<size_t>(oc / MR) * K + kk) * MR + oc % MR] = halfToFloat(half[static_cast<size_t>(oc) * K + kk]);
        L.b.assign(L.outPadded, 0.f);
        r.bytes(L.b.data(), static_cast<size_t>(e.out) * 4);
        for (float v : L.b) if (!std::isfinite(v)) r.ok = false;
        if (!r.ok) { std::fclose(f); err = "truncated or corrupt layer"; return false; }
        net.layers.push_back(std::move(L));
    }
    const bool atEnd = std::fgetc(f) == EOF;
    std::fclose(f);
    if (!atEnd) { err = "trailing bytes after the last layer"; return false; }
    return true;
}

bool run(const Net &net, const float *rgb, float *grid, int threads, const std::atomic<bool> *cancel) {
    auto stop = [&]() { return cancel && cancel->load(); };
    size_t li = 0;
    auto next = [&]() -> const Conv & { return net.layers[li++]; };
    Tensor x(3, kInH, kInW);
    std::memcpy(x.d.data(), rgb, x.d.size() * sizeof(float));

    x = conv(x, next(), 2, 1, 2, false, RELU, 0, threads);
    x = conv(x, next(), 2, 1, 2, false, RELU, 0, threads);
    const int strides[3] = {1, 2, 2};
    const int blocks[3] = {3, 4, 6};
    for (int l = 0; l < 3; ++l) {
        for (int b = 0; b < blocks[l]; ++b) {
            if (stop()) return false;
            const bool top = b == 0;
            const int s = top ? strides[l] : 1;
            const int dil = top ? 1 : 3;
            Tensor res;
            const Tensor *resPtr = &x;
            const char *nm = net.layers[li].name;
            const size_t len = std::strlen(nm);
            if (len > 2 && std::strcmp(nm + len - 2, "ds") == 0) {
                res = conv(x, next(), s, 1, 2, false, NONE, 0, threads);
                resPtr = &res;
            }
            Tensor o = conv(x, next(), s, dil, 2 * dil, false, RELU, 0, threads);
            x = conv(o, next(), 1, dil, 2 * dil, false, RELU, 0, threads, resPtr);
        }
    }
    const int depth[6] = {1, 1, 1, 3, 3, 3};
    const int dils[6][3] = {{1, 0, 0}, {2, 0, 0}, {5, 0, 0}, {8, 3, 2}, {12, 7, 4}, {18, 12, 6}};
    Tensor cat(128 * 6, x.h, x.w);
    for (int i = 0; i < 6; ++i) {
        if (stop()) return false;
        Tensor y = x;
        for (int j = 0; j < depth[i]; ++j) y = conv(y, next(), 1, dils[i][j], dils[i][j], false, RELU, 0, threads);
        std::memcpy(cat.plane(i * 128), y.d.data(), y.d.size() * sizeof(float));
    }
    x = conv(cat, next(), 1, 1, 0, false, RELU, 0, threads);
    x = conv(x, next(), 1, 1, 2, true, PRELU, net.prelu, threads);
    x = conv(x, next(), 1, 1, 2, true, NONE, 0, threads);
    if (x.c != 2 || x.h != kGridH || x.w != kGridW) return false;
    std::memcpy(grid, x.d.data(), x.d.size() * sizeof(float));
    return !stop();
}

}  // namespace kyuv
