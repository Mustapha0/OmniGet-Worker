cmake_minimum_required(VERSION 3.22.1)
project("localmind" C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Inference must always be optimised, even inside a debug APK.
set(CMAKE_BUILD_TYPE Release CACHE STRING "" FORCE)

# ---- llama.cpp configuration -------------------------------------------------
# Pinned release tag. The JNI bridge targets the llama.cpp C API from mid/late 2025
# (llama_vocab_*, llama_memory_*, sampler chains). If you bump the tag and the
# build fails, check llama.h for renamed functions.
set(LLAMA_CPP_GIT_TAG "b6500" CACHE STRING "llama.cpp tag to build")

# Offline/air-gapped builds: clone llama.cpp into app/src/main/cpp/llama.cpp
# and it will be used instead of downloading.
set(LLAMA_CPP_LOCAL_DIR "${CMAKE_CURRENT_SOURCE_DIR}/llama.cpp")

set(BUILD_SHARED_LIBS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL            OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_BACKEND_DL       OFF CACHE BOOL "" FORCE)

if (ANDROID_ABI STREQUAL "arm64-v8a")
    # ARMv8.2 dot-product + fp16 instructions roughly double Q4/Q8 matmul speed.
    # Supported by Cortex-A55/A75 and newer (virtually all phones since ~2018).
    # For very old Cortex-A53-only devices change this to "armv8-a".
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "" FORCE)
endif ()

if (EXISTS "${LLAMA_CPP_LOCAL_DIR}/CMakeLists.txt")
    message(STATUS "Using local llama.cpp at ${LLAMA_CPP_LOCAL_DIR}")
    add_subdirectory(${LLAMA_CPP_LOCAL_DIR} llama-build)
else ()
    message(STATUS "Fetching llama.cpp ${LLAMA_CPP_GIT_TAG}")
    include(FetchContent)
    FetchContent_Declare(
            llama_cpp
            GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
            GIT_TAG ${LLAMA_CPP_GIT_TAG}
            GIT_SHALLOW TRUE
    )
    FetchContent_MakeAvailable(llama_cpp)
endif ()

# ---- JNI bridge --------------------------------------------------------------
add_library(localmind SHARED llama_jni.cpp)
target_link_libraries(localmind PRIVATE llama android log)
target_compile_options(localmind PRIVATE -Wall -Wno-unused-function)
# Android 15+ devices with 16 KB memory pages.
target_link_options(localmind PRIVATE "-Wl,-z,max-page-size=16384")
