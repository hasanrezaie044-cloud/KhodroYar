#!/usr/bin/env bash
# Host (x86-64 Linux) test of the offline assistant engine (android/app/src/main/cpp/agent_engine.cpp) against the
# SAME llama.cpp release the APK uses (b13812). No phone and no real model are needed: mkmodel.py writes a 45 MB
# Qwen3-architecture GGUF with random weights and the real Qwen tokenizer, which is enough to test loading, the
# prefix cache, lazy/forced GBNF tool grammars, cancellation and the context-limit errors deterministically.
#
#   pip install gguf numpy cmake ninja
#   ./build.sh            # downloads/builds llama.cpp b13812 for the host once (~10 min on 2 cores), then runs the test
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
WORK="${WORK:-/tmp/kyagent}"
TAG=b13812
mkdir -p "$WORK"
if [ ! -d "$WORK/llama.cpp-$TAG" ]; then
  curl -sSL "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/$TAG" | tar -xz -C "$WORK"
fi
SRC="$WORK/llama.cpp-$TAG"
if [ ! -f "$WORK/lb/src/libllama.a" ]; then
  cmake -S "$SRC" -B "$WORK/lb" -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DLLAMA_CURL=OFF \
    -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_SERVER=OFF -DGGML_OPENMP=OFF -DGGML_NATIVE=ON
  ninja -C "$WORK/lb" -j"$(nproc)" llama
fi
[ -f "$WORK/tiny-qwen3.gguf" ] || python3 "$HERE/mkmodel.py" "$SRC/models/ggml-vocab-qwen2.gguf" "$WORK/tiny-qwen3.gguf"
CPP="$REPO/android/app/src/main/cpp"
g++ -O2 -std=c++17 -I"$SRC/include" -I"$SRC/ggml/include" -I"$CPP" "$CPP/agent_engine.cpp" "$HERE/test_engine.cpp" -o "$WORK/test_engine" \
  $(find "$WORK/lb" -name "*.a" | grep -E "libllama|libggml" | sort -r) -lpthread
"$WORK/test_engine" "$WORK/tiny-qwen3.gguf" "$HERE/g1.gbnf" 20
