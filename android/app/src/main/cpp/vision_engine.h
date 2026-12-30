// Big round PART B — offline vision engine (llama.cpp + libmtmd), free of JNI so it can be compiled and
// exercised on a desktop as well. One engine = one loaded model; one image is processed at a time.
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

struct llama_model;
struct llama_context;
struct mtmd_context;

namespace kyvision {

struct LoadOptions {
    int n_threads = 4;
    int n_ctx = 4096;
    int n_batch = 512;
    int image_max_tokens = 1024;  // caps the vision tokens (and the RAM/time) of one image
};

struct Token {
    std::string piece;
    float prob;  // softmax probability of the chosen (greedy) token, 0..1
};

struct RunResult {
    bool ok = false;
    bool cancelled = false;
    std::string error;
    std::string text;
    std::vector<Token> tokens;
    int64_t encode_ms = 0;
    int64_t generate_ms = 0;
    int prompt_tokens = 0;
};

class Engine {
public:
    ~Engine();
    /** Returns "" on success, otherwise a short English reason (the app shows its own Persian text). */
    std::string load(const std::string &model_path, const std::string &mmproj_path, const LoadOptions &opt);
    /**
     * One image (packed RGB, 3 bytes per pixel) + a user prompt → greedy completion.
     * [on_token] may return false to stop early. The KV cache is cleared first, so calls are independent.
     */
    RunResult run(const uint8_t *rgb, uint32_t w, uint32_t h, const std::string &system, const std::string &prompt,
                  int max_tokens, const std::function<bool(const Token &)> &on_token);
    void cancel() { cancel_.store(true); }
    void release();
    bool loaded() const { return model_ != nullptr && ctx_ != nullptr && vision_ != nullptr; }

private:
    llama_model *model_ = nullptr;
    llama_context *ctx_ = nullptr;
    mtmd_context *vision_ = nullptr;
    LoadOptions opt_;
    std::atomic<bool> cancel_{false};
};

/** Probability of [chosen] under softmax([logits]); numerically stable. */
float softmax_prob(const float *logits, int n, int chosen);

}  // namespace kyvision
