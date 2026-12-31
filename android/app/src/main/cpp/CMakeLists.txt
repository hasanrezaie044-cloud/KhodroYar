# Big round PART B — «گزارش‌خوان هوشمند آفلاین» runtime.
#
# arm64-v8a release builds link the pinned llama.cpp (+ libmtmd for images) into ONE shared library,
# libkyvision.so. Every other ABI — and debug builds unless asked — gets a tiny stub with the same JNI
# surface that only reports "not available". The stubs exist so the APK still installs on 32-bit ARM
# and x86 devices/emulators (an APK whose only native code is arm64 is rejected there with
# INSTALL_FAILED_NO_MATCHING_ABIS) and nothing else in the app changes for them.
#
# The llama.cpp source is NOT vendored in Git: it is downloaded once at build time from the pinned
# GitHub tag and verified against a SHA-256 before it is used. Model weights are never part of the build.
cmake_minimum_required(VERSION 3.22.1)
project(kyvision C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

option(KY_VISION_RUNTIME "Build the real llama.cpp runtime (arm64-v8a only)" OFF)

# Keep in sync with VisionModelManifest.RUNTIME_VERSION (Kotlin) — a unit test compares them.
set(KY_LLAMA_TAG "b13812")
set(KY_LLAMA_SHA256 "78b497e77fcf1515250e800e2c7fec4ed3205fe2d2c1a76113971fe3d0612dc7")

# 16 KB pages (Android 15+ devices) — the release audit checks every LOAD segment.
set(KY_LINK_FLAGS "-Wl,-z,max-page-size=16384" "-Wl,--gc-sections" "-Wl,--exclude-libs,ALL")

if (KY_VISION_RUNTIME AND ANDROID_ABI STREQUAL "arm64-v8a")
    # ---------------------------------------------------------------- pinned, verified source
    set(KY_CACHE "${CMAKE_CURRENT_LIST_DIR}/../../../../.native-cache")
    set(KY_ARCHIVE "${KY_CACHE}/llama.cpp-${KY_LLAMA_TAG}.tar.gz")
    set(KY_SRC "${KY_CACHE}/llama.cpp-${KY_LLAMA_TAG}")
    file(MAKE_DIRECTORY "${KY_CACHE}")
    file(LOCK "${KY_CACHE}/.lock" GUARD PROCESS TIMEOUT 1800)
    if (NOT EXISTS "${KY_SRC}/CMakeLists.txt")
        if (EXISTS "${KY_ARCHIVE}")
            file(SHA256 "${KY_ARCHIVE}" KY_HAVE)
            if (NOT KY_HAVE STREQUAL KY_LLAMA_SHA256)
                file(REMOVE "${KY_ARCHIVE}")
            endif()
        endif()
        if (NOT EXISTS "${KY_ARCHIVE}")
            message(STATUS "kyvision: downloading llama.cpp ${KY_LLAMA_TAG}")
            file(DOWNLOAD "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/${KY_LLAMA_TAG}"
                "${KY_ARCHIVE}.part" EXPECTED_HASH SHA256=${KY_LLAMA_SHA256} TLS_VERIFY ON STATUS KY_DL)
            list(GET KY_DL 0 KY_DL_CODE)
            if (NOT KY_DL_CODE EQUAL 0)
                file(REMOVE "${KY_ARCHIVE}.part")
                message(FATAL_ERROR "kyvision: llama.cpp download failed: ${KY_DL}")
            endif()
            file(RENAME "${KY_ARCHIVE}.part" "${KY_ARCHIVE}")
        endif()
        file(REMOVE_RECURSE "${KY_SRC}.tmp")
        file(ARCHIVE_EXTRACT INPUT "${KY_ARCHIVE}" DESTINATION "${KY_SRC}.tmp")
        file(RENAME "${KY_SRC}.tmp/llama.cpp-${KY_LLAMA_TAG}" "${KY_SRC}")
        file(REMOVE_RECURSE "${KY_SRC}.tmp")
    endif()
    file(LOCK "${KY_CACHE}/.lock" RELEASE)

    # ---------------------------------------------------------------- llama.cpp options
    set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
    set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
    set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
    set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
    set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
    set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
    set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
    set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
    set(GGML_CPU_KLEIDIAI OFF CACHE BOOL "" FORCE)
    set(GGML_BACKEND_DL OFF CACHE BOOL "" FORCE)
    set(GGML_CCACHE OFF CACHE BOOL "" FORCE)
    # ARMv8.2 dot-product + fp16: every recent phone SoC (incl. Exynos 2200). The Kotlin side reads the CPU
    # features BEFORE System.loadLibrary, so an older core never executes one of these instructions.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
    add_subdirectory("${KY_SRC}" llama-build EXCLUDE_FROM_ALL)

    # 7.2.0: the offline assistant engine (agent_*.cpp) is additive; the reader's files above are unchanged.
    add_library(kyvision SHARED vision_engine.cpp vision_jni.cpp agent_engine.cpp agent_jni.cpp)
    target_compile_definitions(kyvision PRIVATE KY_LLAMA_TAG="${KY_LLAMA_TAG}" KY_VISION_REAL=1)
    target_compile_options(kyvision PRIVATE -Wno-deprecated-declarations -fvisibility=hidden)
    target_link_libraries(kyvision PRIVATE mtmd llama ggml android log)
else()
    add_library(kyvision SHARED vision_stub.cpp agent_stub.cpp)
    target_compile_definitions(kyvision PRIVATE KY_LLAMA_TAG="${KY_LLAMA_TAG}")
    target_link_libraries(kyvision PRIVATE log)
endif()
target_link_options(kyvision PRIVATE ${KY_LINK_FLAGS})

# 7.1.0 «صاف‌کن هوشمند»: the UVDoc page-unwarping engine — plain C++17, no third-party code, almost nothing from libc++
# (pthreads, no exceptions/RTTI). Built for arm64-v8a (phones) and x86_64 (the CI emulator) only: 32-bit devices just
# show «not supported» and every KB counts against the APK budget. Always optimised, also in debug builds (an -O0
# build would need minutes per page). The model weights are downloaded on demand, never part of the build.
if (ANDROID_ABI STREQUAL "arm64-v8a" OR ANDROID_ABI STREQUAL "x86_64")
    add_library(kydewarp SHARED uvdoc.cpp uvdoc_jni.cpp)
    target_compile_options(kydewarp PRIVATE -O3 -fno-exceptions -fno-rtti -fvisibility=hidden -ffunction-sections -fdata-sections)
    target_link_libraries(kydewarp PRIVATE log)
    target_link_options(kydewarp PRIVATE ${KY_LINK_FLAGS})
endif()
