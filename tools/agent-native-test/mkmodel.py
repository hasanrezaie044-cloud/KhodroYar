# Tiny random-weight qwen3 GGUF with the real Qwen2/3 tokenizer + Qwen3 tool tokens (host test only).
import sys
import gguf, numpy as np
src = gguf.GGUFReader(sys.argv[1] if len(sys.argv) > 1 else '/tmp/llama.cpp-b13812/models/ggml-vocab-qwen2.gguf')
f = src.fields['tokenizer.ggml.tokens']; toks = [bytes(f.parts[i]) for i in f.data]
tt = src.fields['tokenizer.ggml.token_type']; types = [int(tt.parts[i][0]) for i in tt.data]
m = src.fields['tokenizer.ggml.merges']; merges = [bytes(m.parts[i]).decode('utf-8') for i in m.data]
extra = {151657: b'<tool_call>', 151658: b'</tool_call>', 151665: b'<tool_response>', 151666: b'</tool_response>', 151667: b'<think>', 151668: b'</think>'}
for k, v in extra.items(): toks[k] = v; types[k] = 4  # USER_DEFINED, as in Qwen3 GGUFs
n_vocab = len(toks); E = 64; L = 2; H = 4; KV = 2; D = 16; FF = 128
w = gguf.GGUFWriter(sys.argv[2] if len(sys.argv) > 2 else '/tmp/agent/tiny-qwen3.gguf', 'qwen3')
w.add_name('tiny'); w.add_block_count(L); w.add_context_length(4096); w.add_embedding_length(E)
w.add_feed_forward_length(FF); w.add_head_count(H); w.add_head_count_kv(KV); w.add_key_length(D); w.add_value_length(D)
w.add_rope_freq_base(1e6); w.add_layer_norm_rms_eps(1e-6); w.add_file_type(0)
w.add_tokenizer_model('gpt2'); w.add_tokenizer_pre('qwen2')
w.add_token_list(toks); w.add_token_types(types); w.add_token_merges(merges)
w.add_eos_token_id(151645); w.add_pad_token_id(151643); w.add_bos_token_id(151643); w.add_add_bos_token(False)
rng = np.random.default_rng(7)
def t(name, *shape): w.add_tensor(name, (rng.standard_normal(shape) * 0.2).astype(np.float32))
t('token_embd.weight', n_vocab, E); w.add_tensor('output_norm.weight', np.ones(E, np.float32))
for i in range(L):
    p = f'blk.{i}.'
    w.add_tensor(p+'attn_norm.weight', np.ones(E, np.float32)); w.add_tensor(p+'ffn_norm.weight', np.ones(E, np.float32))
    t(p+'attn_q.weight', H*D, E); t(p+'attn_k.weight', KV*D, E); t(p+'attn_v.weight', KV*D, E); t(p+'attn_output.weight', E, H*D)
    w.add_tensor(p+'attn_q_norm.weight', np.ones(D, np.float32)); w.add_tensor(p+'attn_k_norm.weight', np.ones(D, np.float32))
    t(p+'ffn_gate.weight', FF, E); t(p+'ffn_up.weight', FF, E); t(p+'ffn_down.weight', E, FF)
w.write_header_to_file(); w.write_kv_data_to_file(); w.write_tensors_to_file(); w.close()
print('ok', n_vocab)
