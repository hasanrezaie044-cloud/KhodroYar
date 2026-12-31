#include "agent_engine.h"
#include <cstdio>
#include <cstring>
#include <fstream>
#include <sstream>
int main(int argc, char **argv) {
    kyagent::ChatEngine e;
    kyagent::LoadOptions lo; lo.n_threads = 2; lo.n_ctx = 2048;
    std::string err = e.load(argv[1], lo);
    printf("load=[%s]\n", err.c_str()); if (!err.empty()) return 1;
    std::ifstream gf(argv[2]); std::stringstream gs; gs << gf.rdbuf(); std::string grammar = gs.str();
    printf("grammar_check=[%s]\n", e.check_grammar(grammar).c_str());
    printf("tool tokens=%d\n", e.count_tokens("<tool_call>"));
    std::string sys = "<|im_start|>system\nدستیار فارسی خودرویار هستی.<|im_end|>\n";
    std::string p1 = sys + "<|im_start|>user\nاین ماه چقدر بنزین زدم؟<|im_end|>\n<|im_start|>assistant\n";
    int fails = 0;
    for (int seed = 1; seed <= (argc > 3 ? atoi(argv[3]) : 20); ++seed) {
        kyagent::GenerateOptions g; g.grammar = grammar; g.lazy = false; g.max_tokens = 200; g.seed = seed; g.temperature = 1.0f; g.top_k = 200; g.top_p = 1.0f;
        std::string streamed;
        auto r = e.generate(p1, g, [&](const std::string &d) { streamed += d; return true; });
        bool same = streamed == r.text;
        printf("seed=%d ok=%d err=%s trunc=%d prompt=%d reused=%d gen=%d same=%d text=%s\n", seed, r.ok, r.error.c_str(), r.truncated, r.prompt_tokens, r.reused_tokens, r.generated_tokens, same, r.text.c_str());
        if (!r.ok || r.truncated || !same) ++fails;
    }
    // lazy, unconstrained text
    kyagent::GenerateOptions g2; g2.grammar = grammar; g2.lazy = true; g2.max_tokens = 30;
    auto r2 = e.generate(p1 + "x", g2, nullptr);
    printf("lazy ok=%d err=%s reused=%d gen=%d\n", r2.ok, r2.error.c_str(), r2.reused_tokens, r2.generated_tokens);
    kyagent::GenerateOptions g3; g3.max_tokens = 5000;
    auto r3 = e.generate(p1, g3, nullptr);
    printf("toolong err=%s\n", r3.error.c_str());
    printf("FAILS=%d\n", fails);
    return fails;
}
