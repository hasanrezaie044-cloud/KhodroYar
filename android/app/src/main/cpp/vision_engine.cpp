// Big round PART B — see vision_engine.h.
#include "vision_engine.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <new>

#include "llama.h"
#include "mtmd.h"
#include "mtmd-helper.h"

namespace kyvision {

namespace {
int64_t now_ms() {
    return std::chrono::duration_cast<std::chrono::milliseconds>(
               std::chrono::steady_clock::now().time_since_epoch()).count();
}

bool abort_cb(void *data) { return static_cast<std::atomic<bool> *>(data)->load(); }

void quiet_log(enum ggml_log_level level, const char *text, void *) {
    // Report contents never reach the log: llama.cpp only logs model/loader metadata at WARN+.
    (void) level; (void) text;
}

std::string piece_of(const llama_vocab *vocab, llama_token tok) {
    char buf[256];
    int n = llama_token_to_piece(vocab, tok, buf, sizeof(buf), 0, false);
    if (n < 0) {
        std::string big(static_cast<size_t>(-n), '\0');
        n = llama_token_to_piece(vocab, tok, big.data(), static_cast<int32_t>(big.size()), 0, false);
        return n > 0 ? big.substr(0, static_cast<size_t>(n)) : std::string();
    }
    return std::string(buf, static_cast<size_t>(n));
}
}  // namespace

float softmax_prob(const float *logits, int n, int chosen) {
    if (n <= 0 || chosen < 0 || chosen >= n) return 0.0f;
    float mx = logits[0];
    for (int i = 1; i < n; ++i) mx = std::max(mx, logits[i]);
    double sum = 0.0;
    for (int i = 0; i < n; ++i) sum += std::exp(static_cast<double>(logits[i] - mx));
    if (!(sum > 0.0)) return 0.0f;
    return static_cast<float>(std::exp(static_cast<double>(logits[chosen] - mx)) / sum);
}

Engine::~Engine() { release(); }

void Engine::release() {
    if (vision_) { mtmd_free(vision_); vision_ = nullptr; }
    if (ctx_) { llama_free(ctx_); ctx_ = nullptr; }
    if (model_) { llama_model_free(model_); model_ = nullptr; }
}

std::string Engine::load(const std::string &model_path, const std::string &mmproj_path, const LoadOptions &opt) {
    release();
    opt_ = opt;
    cancel_.store(false);
    try {
        static bool backend = false;
        if (!backend) {
            llama_log_set(quiet_log, nullptr);
            mtmd_helper_log_set(quiet_log, nullptr);
            llama_backend_init();
            backend = true;
        }
        llama_model_params mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        mp.load_mode = LLAMA_LOAD_MODE_MMAP;   // file-backed weights, never mlock'ed
        model_ = llama_model_load_from_file(model_path.c_str(), mp);
        if (!model_) return "model_load_failed";

        llama_context_params cp = llama_context_default_params();
        cp.n_ctx = static_cast<uint32_t>(opt.n_ctx);
        cp.n_batch = static_cast<uint32_t>(opt.n_batch);
        cp.n_ubatch = static_cast<uint32_t>(std::max(opt.n_batch, opt.image_max_tokens));
        cp.n_threads = opt.n_threads;
        cp.n_threads_batch = opt.n_threads;
        cp.no_perf = true;
        ctx_ = llama_init_from_model(model_, cp);
        if (!ctx_) { release(); return "context_failed"; }
        llama_set_abort_callback(ctx_, abort_cb, &cancel_);

        mtmd_context_params vp = mtmd_context_params_default();
        vp.use_gpu = false;
        vp.print_timings = false;
        vp.n_threads = opt.n_threads;
        vp.warmup = false;
        vp.image_max_tokens = opt.image_max_tokens;
        vision_ = mtmd_init_from_file(mmproj_path.c_str(), model_, vp);
        if (!vision_) { release(); return "mmproj_load_failed"; }
        if (!mtmd_support_vision(vision_)) { release(); return "mmproj_without_vision"; }
        return "";
    } catch (const std::bad_alloc &) {
        release();
        return "out_of_memory";
    } catch (...) {
        release();
        return "load_exception";
    }
}

RunResult Engine::run(const uint8_t *rgb, uint32_t w, uint32_t h, const std::string &system, const std::string &prompt,
                      int max_tokens, const std::function<bool(const Token &)> &on_token) {
    RunResult r;
    if (!loaded()) { r.error = "not_loaded"; return r; }
    if (!rgb || w < 8 || h < 8) { r.error = "bad_image"; return r; }
    cancel_.store(false);
    mtmd_bitmap *bitmap = nullptr;
    mtmd_input_chunks *chunks = nullptr;
    llama_batch_ext *batch = nullptr;
    try {
        llama_memory_clear(llama_get_memory(ctx_), true);
        const llama_vocab *vocab = llama_model_get_vocab(model_);
        const int n_vocab = llama_vocab_n_tokens(vocab);

        bitmap = mtmd_bitmap_init(w, h, rgb);
        if (!bitmap) { r.error = "bitmap_failed"; return r; }

        // Qwen3-VL chat format (ChatML). libmtmd wraps the marker in <|vision_start|>…<|vision_end|>.
        std::string text;
        if (!system.empty()) text += "<|im_start|>system\n" + system + "<|im_end|>\n";
        text += "<|im_start|>user\n";
        text += mtmd_default_marker();
        text += prompt;
        text += "<|im_end|>\n<|im_start|>assistant\n";

        mtmd_input_text input{text.c_str(), text.size(), true, true};
        chunks = mtmd_input_chunks_init();
        const mtmd_bitmap *bitmaps[] = {bitmap};
        int32_t tr = mtmd_tokenize(vision_, chunks, &input, bitmaps, 1);
        if (tr != 0) { r.error = tr == 2 ? "image_preprocess_failed" : "tokenize_failed"; throw 0; }
        r.prompt_tokens = static_cast<int>(mtmd_helper_get_n_tokens(chunks));
        if (r.prompt_tokens + max_tokens + 8 > opt_.n_ctx) { r.error = "context_too_small"; throw 0; }

        int64_t t0 = now_ms();
        llama_pos n_past = 0;
        if (mtmd_helper_eval_chunks(vision_, ctx_, chunks, 0, 0, opt_.n_batch, true, &n_past) != 0) {
            if (cancel_.load()) { r.cancelled = true; r.error = "cancelled"; } else r.error = "encode_failed";
            throw 0;
        }
        r.encode_ms = now_ms() - t0;
        mtmd_bitmap_free(bitmap); bitmap = nullptr;   // free the RGB copy before generating
        mtmd_input_chunks_free(chunks); chunks = nullptr;

        t0 = now_ms();
        batch = llama_batch_ext_init(ctx_);
        for (int i = 0; i < max_tokens; ++i) {
            if (cancel_.load()) { r.cancelled = true; r.error = "cancelled"; break; }
            const float *logits = llama_get_logits_ith(ctx_, -1);
            if (!logits) { r.error = "no_logits"; break; }
            int best = 0;
            for (int k = 1; k < n_vocab; ++k) if (logits[k] > logits[best]) best = k;
            const float p = softmax_prob(logits, n_vocab, best);
            const llama_token tok = static_cast<llama_token>(best);
            if (llama_vocab_is_eog(vocab, tok)) break;
            Token t{piece_of(vocab, tok), p};
            r.text += t.piece;
            r.tokens.push_back(t);
            if (on_token && !on_token(t)) { r.cancelled = true; r.error = "cancelled"; break; }

            llama_batch_ext_clear(batch);
            const int32_t idx = llama_batch_ext_add_token(batch, 0, tok);
            if (idx < 0) { r.error = "batch_failed"; break; }
            llama_pos pos = n_past++;
            llama_batch_ext_set_pos(batch, idx, &pos);
            llama_batch_ext_set_output_logits(batch, idx, true);
            const int32_t dr = llama_process(ctx_, LLAMA_PROCESS_TYPE_DECODE, batch);
            if (dr != 0) {
                if (cancel_.load() || dr == 2) { r.cancelled = true; r.error = "cancelled"; } else r.error = "decode_failed";
                break;
            }
        }
        r.generate_ms = now_ms() - t0;
        r.ok = r.error.empty();
    } catch (const std::bad_alloc &) {
        r.ok = false;
        r.error = "out_of_memory";
    } catch (...) {
        r.ok = false;
        if (r.error.empty()) r.error = "run_exception";
    }
    if (batch) llama_batch_ext_free(batch);
    if (chunks) mtmd_input_chunks_free(chunks);
    if (bitmap) mtmd_bitmap_free(bitmap);
    if (ctx_) llama_memory_clear(llama_get_memory(ctx_), true);
    return r;
}

}  // namespace kyvision
