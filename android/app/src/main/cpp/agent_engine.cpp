// 7.2.0 — see agent_engine.h.
#include "agent_engine.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <mutex>
#include <new>

#include "llama.h"

namespace kyagent {

namespace {
int64_t now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now().time_since_epoch()).count();
}

bool abort_cb(void *data) { return static_cast<std::atomic<bool> *>(data)->load(); }

void quiet_log(enum ggml_log_level, const char *, void *) {}

std::once_flag backend_once;

std::string piece_of(const llama_vocab *vocab, llama_token tok) {
    char buf[256];
    int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, true);
    if (n < 0) {
        std::string big(static_cast<size_t>(-n), '\0');
        n = llama_token_to_piece(vocab, tok, big.data(), static_cast<int32_t>(big.size()), 0, true);
        return n > 0 ? big.substr(0, static_cast<size_t>(n)) : std::string();
    }
    return std::string(buf, static_cast<size_t>(n));
}

struct SamplerSet {
    llama_sampler *chain = nullptr;
    llama_sampler *grammar = nullptr;
    ~SamplerSet() {
        if (chain) llama_sampler_free(chain);
        if (grammar) llama_sampler_free(grammar);
    }
};
}  // namespace

size_t complete_utf8_prefix(const std::string &s) {
    size_t i = 0, ok = 0;
    while (i < s.size()) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        size_t len = c < 0x80 ? 1 : (c >> 5) == 0x6 ? 2 : (c >> 4) == 0xE ? 3 : (c >> 3) == 0x1E ? 4 : 1;
        if (i + len > s.size()) break;   // unfinished sequence at the end: wait for the next piece
        i += len;
        ok = i;
    }
    return ok;
}

ChatEngine::~ChatEngine() { release(); }

void ChatEngine::release() {
    if (ctx_) { llama_free(ctx_); ctx_ = nullptr; }
    if (model_) { llama_model_free(model_); model_ = nullptr; }
    cached_.clear();
    tool_token_ = -1;
}

void ChatEngine::forget_cache() {
    cached_.clear();
    if (ctx_) llama_memory_clear(llama_get_memory(ctx_), true);
}

std::string ChatEngine::load(const std::string &model_path, const LoadOptions &opt) {
    release();
    opt_ = opt;
    cancel_.store(false);
    try {
        std::call_once(backend_once, [] {
            llama_log_set(quiet_log, nullptr);
            llama_backend_init();
        });
        llama_model_params mp = llama_model_default_params();
        mp.n_gpu_layers = 0;                      // CPU only: Vulkan on Exynos/Xclipse is slower and needs more RAM
        mp.load_mode = LLAMA_LOAD_MODE_MMAP;      // file-backed weights (shared page cache with the reader's file)
        model_ = llama_model_load_from_file(model_path.c_str(), mp);
        if (!model_) return "model_load_failed";

        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = static_cast<uint32_t>(opt.n_ctx);
        cp.n_batch = static_cast<uint32_t>(opt.n_batch);
        cp.n_ubatch = static_cast<uint32_t>(opt.n_batch);
        cp.n_seq_max = 1;
        cp.n_threads = opt.n_threads;
        cp.n_threads_batch = opt.n_threads;
        cp.no_perf = true;
        ctx_ = llama_init_from_model(model_, cp);
        if (!ctx_) { release(); return "context_failed"; }
        llama_set_abort_callback(ctx_, abort_cb, &cancel_);

        const std::vector<int32_t> t = tokenize("<tool_call>");
        tool_token_ = t.size() == 1 ? t[0] : -1;
        return "";
    } catch (const std::bad_alloc &) {
        release();
        return "out_of_memory";
    } catch (...) {
        release();
        return "load_exception";
    }
}

std::vector<int32_t> ChatEngine::tokenize(const std::string &text) const {
    if (!model_) return {};
    const llama_vocab *vocab = llama_model_get_vocab(model_);
    std::vector<int32_t> out(text.size() + 16);
    int32_t n = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), out.data(), static_cast<int32_t>(out.size()), false, true);
    if (n < 0) {
        if (n == INT32_MIN) return {};
        out.resize(static_cast<size_t>(-n));
        n = llama_tokenize(vocab, text.c_str(), static_cast<int32_t>(text.size()), out.data(), static_cast<int32_t>(out.size()), false, true);
        if (n < 0) return {};
    }
    out.resize(static_cast<size_t>(n));
    return out;
}

int ChatEngine::count_tokens(const std::string &text) const {
    if (!model_) return -1;
    return static_cast<int>(tokenize(text).size());
}

std::string ChatEngine::check_grammar(const std::string &grammar) const {
    if (!model_) return "not_loaded";
    if (grammar.empty()) return "";
    llama_sampler *g = llama_sampler_init_grammar(llama_model_get_vocab(model_), grammar.c_str(), "root");
    if (!g) return "grammar_invalid";
    llama_sampler_free(g);
    return "";
}

GenerateResult ChatEngine::generate(const std::string &prompt, const GenerateOptions &gen,
                                    const std::function<bool(const std::string &)> &on_text) {
    GenerateResult r;
    if (!loaded()) { r.error = "not_loaded"; return r; }
    cancel_.store(false);
    llama_batch_ext *batch = nullptr;
    try {
        const llama_vocab *vocab = llama_model_get_vocab(model_);
        const int n_vocab = llama_vocab_n_tokens(vocab);
        const std::vector<int32_t> tokens = tokenize(prompt);
        if (tokens.empty()) { r.error = "tokenize_failed"; return r; }
        r.prompt_tokens = static_cast<int>(tokens.size());
        if (r.prompt_tokens + gen.max_tokens + 8 > opt_.n_ctx) { r.error = "prompt_too_long"; return r; }

        // ---------------------------------------------------------------- samplers
        SamplerSet s;
        llama_sampler_chain_params sp = llama_sampler_chain_default_params();
        sp.no_perf = true;
        s.chain = llama_sampler_chain_init(sp);
        if (gen.repeat_penalty > 1.0f) llama_sampler_chain_add(s.chain, llama_sampler_init_penalties(n_vocab, 64, gen.repeat_penalty, 0.0f, 0.0f));
        if (gen.temperature <= 0.0f) {
            llama_sampler_chain_add(s.chain, llama_sampler_init_greedy());
        } else {
            llama_sampler_chain_add(s.chain, llama_sampler_init_top_k(std::max(1, gen.top_k)));
            llama_sampler_chain_add(s.chain, llama_sampler_init_top_p(gen.top_p, 1));
            llama_sampler_chain_add(s.chain, llama_sampler_init_temp(gen.temperature));
            llama_sampler_chain_add(s.chain, llama_sampler_init_dist(gen.seed));
        }
        if (!gen.grammar.empty()) {
            if (gen.lazy) {
                if (tool_token_ < 0) { r.error = "no_tool_token"; return r; }
                const llama_token trig[] = {tool_token_};
                s.grammar = llama_sampler_init_grammar_lazy_patterns(vocab, gen.grammar.c_str(), "root", nullptr, 0, trig, 1);
            } else {
                s.grammar = llama_sampler_init_grammar(vocab, gen.grammar.c_str(), "root");
            }
            if (!s.grammar) { r.error = "grammar_invalid"; return r; }
        }

        // ---------------------------------------------------------------- prefill (reusing the cached prefix)
        llama_memory_t mem = llama_get_memory(ctx_);
        size_t common = 0;
        while (common < cached_.size() && common < tokens.size() && cached_[common] == tokens[common]) ++common;
        if (common == tokens.size()) --common;   // the last prompt token must be evaluated again for fresh logits
        if (common < cached_.size()) {
            if (!llama_memory_seq_rm(mem, 0, static_cast<llama_pos>(common), -1)) {
                llama_memory_clear(mem, true);
                common = 0;
            }
            cached_.resize(common);
        }
        r.reused_tokens = static_cast<int>(common);

        int64_t t0 = now_ms();
        batch = llama_batch_ext_init(ctx_);
        size_t i = common;
        while (i < tokens.size()) {
            llama_batch_ext_clear(batch);
            const size_t end = std::min(tokens.size(), i + static_cast<size_t>(opt_.n_batch));
            for (size_t k = i; k < end; ++k) {
                const int32_t idx = llama_batch_ext_add_token(batch, 0, tokens[k]);
                if (idx < 0) { r.error = "batch_failed"; throw 0; }
                const llama_pos pos = static_cast<llama_pos>(k);
                llama_batch_ext_set_pos(batch, idx, &pos);
                llama_batch_ext_set_output_logits(batch, idx, k + 1 == tokens.size());
            }
            const int32_t dr = llama_process(ctx_, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (dr != 0) {
                // A failed batch leaves an unknown KV state: drop the cache entirely.
                llama_memory_clear(mem, true); cached_.clear();
                if (cancel_.load() || dr == 2) { r.cancelled = true; r.error = "cancelled"; } else r.error = "decode_failed";
                throw 0;
            }
            cached_.insert(cached_.end(), tokens.begin() + static_cast<long>(i), tokens.begin() + static_cast<long>(end));
            i = end;
        }
        r.prefill_ms = now_ms() - t0;

        // ---------------------------------------------------------------- generation
        t0 = now_ms();
        std::vector<llama_token_data> cur(static_cast<size_t>(n_vocab));
        size_t emitted = 0;
        llama_pos n_past = static_cast<llama_pos>(cached_.size());
        bool finished = false;
        for (int step = 0; step < gen.max_tokens; ++step) {
            if (cancel_.load()) { r.cancelled = true; r.error = "cancelled"; break; }
            const float *logits = llama_get_logits_ith(ctx_, -1);
            if (!logits) { r.error = "no_logits"; break; }
            auto fill = [&] {
                for (int k = 0; k < n_vocab; ++k) cur[static_cast<size_t>(k)] = llama_token_data{k, logits[k], 0.0f};
                return llama_token_data_array{cur.data(), cur.size(), -1, false};
            };
            llama_token_data_array arr = fill();
            llama_sampler_apply(s.chain, &arr);
            if (arr.selected < 0 || arr.selected >= static_cast<int64_t>(arr.size)) { r.error = "sample_failed"; break; }
            llama_token tok = arr.data[arr.selected].id;
            if (s.grammar) {
                // Fast path: the unconstrained choice is usually already valid. Otherwise constrain the full vocabulary.
                llama_token_data one{tok, 1.0f, 0.0f};
                llama_token_data_array single{&one, 1, -1, false};
                llama_sampler_apply(s.grammar, &single);
                if (std::isinf(single.data[0].logit) && single.data[0].logit < 0) {
                    arr = fill();
                    llama_sampler_apply(s.grammar, &arr);
                    llama_sampler_apply(s.chain, &arr);
                    if (arr.selected < 0 || arr.selected >= static_cast<int64_t>(arr.size) ||
                        (std::isinf(arr.data[arr.selected].logit) && arr.data[arr.selected].logit < 0)) { r.error = "grammar_dead_end"; break; }
                    tok = arr.data[arr.selected].id;
                }
                llama_sampler_accept(s.grammar, tok);
            }
            llama_sampler_accept(s.chain, tok);
            if (llama_vocab_is_eog(vocab, tok)) { finished = true; break; }
            r.text += piece_of(vocab, tok);
            ++r.generated_tokens;
            const size_t ready = complete_utf8_prefix(r.text);
            if (ready > emitted) {
                const std::string delta = r.text.substr(emitted, ready - emitted);
                emitted = ready;
                if (on_text && !on_text(delta)) { r.cancelled = true; r.error = "cancelled"; break; }
            }
            llama_batch_ext_clear(batch);
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tok);
            if (idx < 0) { r.error = "batch_failed"; break; }
            const llama_pos pos = n_past;
            llama_batch_ext_set_pos(batch, idx, &pos);
            llama_batch_ext_set_output_logits(batch, idx, true);
            const int32_t dr = llama_process(ctx_, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (dr != 0) {
                llama_memory_clear(mem, true); cached_.clear();
                if (cancel_.load() || dr == 2) { r.cancelled = true; r.error = "cancelled"; } else r.error = "decode_failed";
                break;
            }
            cached_.push_back(tok);
            ++n_past;
        }
        if (!finished && r.error.empty()) r.truncated = true;
        r.generate_ms = now_ms() - t0;
        r.ok = r.error.empty();
    } catch (const std::bad_alloc &) {
        r.ok = false;
        r.error = "out_of_memory";
        if (ctx_) llama_memory_clear(llama_get_memory(ctx_), true);
        cached_.clear();
    } catch (...) {
        r.ok = false;
        if (r.error.empty()) r.error = "generate_exception";
    }
    if (batch) llama_batch_ext_free(batch);
    return r;
}

}  // namespace kyagent
