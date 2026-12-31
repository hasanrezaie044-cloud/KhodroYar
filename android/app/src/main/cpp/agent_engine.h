// 7.2.0 — offline text-chat engine for the assistant («هوش آفلاین Qwen»). ADDITIVE to libkyvision: it shares the
// pinned llama.cpp build and the reader's already-downloaded Qwen3-VL language-model file, but it never touches the
// reader's engine (vision_engine.*), its JNI functions or its context. Free of JNI so it can be built and exercised on
// a desktop with a tiny synthetic model (see tools/agent-native-test).
#pragma once

#include <atomic>
#include <cstdint>
#include <functional>
#include <string>
#include <vector>

struct llama_model;
struct llama_context;

namespace kyagent {

struct LoadOptions {
    int n_threads = 4;
    int n_ctx = 3072;
    int n_batch = 512;
};

struct GenerateOptions {
    /** GBNF grammar ("" = unconstrained). Root rule is "root". */
    std::string grammar;
    /** true: the grammar only starts at the `<tool_call>` token (free text before it); false: the whole reply is constrained. */
    bool lazy = true;
    int max_tokens = 384;
    float temperature = 0.2f;
    int top_k = 20;
    float top_p = 0.8f;
    float repeat_penalty = 1.05f;
    uint32_t seed = 42;
};

struct GenerateResult {
    bool ok = false;
    bool cancelled = false;
    bool truncated = false;   // max_tokens reached before an end-of-turn token
    std::string error;
    std::string text;
    int prompt_tokens = 0;
    int reused_tokens = 0;     // prompt prefix that was already in the KV cache (not evaluated again)
    int generated_tokens = 0;
    int64_t prefill_ms = 0;
    int64_t generate_ms = 0;
};

/** Validates UTF-8 text; returns how many leading bytes form complete code points (rest is an unfinished sequence). */
size_t complete_utf8_prefix(const std::string &s);

class ChatEngine {
public:
    ~ChatEngine();
    /** Language model only (no projector). Returns "" on success or a short English error code. */
    std::string load(const std::string &model_path, const LoadOptions &opt);
    /**
     * [prompt] is the complete ChatML text ending in "<|im_start|>assistant\n". The longest common token prefix with
     * the previous call is reused from the KV cache. [on_text] receives complete UTF-8 deltas; returning false stops.
     */
    GenerateResult generate(const std::string &prompt, const GenerateOptions &gen, const std::function<bool(const std::string &)> &on_text);
    /** Number of tokens of [text] (special tokens parsed), or -1. */
    int count_tokens(const std::string &text) const;
    /** "" when [grammar] parses against this vocabulary, else "grammar_invalid". */
    std::string check_grammar(const std::string &grammar) const;
    void cancel() { cancel_.store(true); }
    void forget_cache();
    void release();
    bool loaded() const { return model_ != nullptr && ctx_ != nullptr; }
    int n_ctx() const { return opt_.n_ctx; }

private:
    std::vector<int32_t> tokenize(const std::string &text) const;
    llama_model *model_ = nullptr;
    llama_context *ctx_ = nullptr;
    LoadOptions opt_;
    std::atomic<bool> cancel_{false};
    std::vector<int32_t> cached_;   // tokens currently in KV sequence 0, in order
    int32_t tool_token_ = -1;       // id of "<tool_call>" when it is a single token
};

}  // namespace kyagent
