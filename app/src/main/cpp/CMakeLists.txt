# Native side of the Nurture pt1 creature: llama.cpp plus a small JNI bridge.
cmake_minimum_required(VERSION 3.22.1)
project(nurture_llm C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)  # static llama libs go into our shared library

# llama.cpp is vendored (CPU backend only) in third_party/llama.cpp.
set(LLAMA_SRC ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party/llama.cpp)

# Keep the build small: just the library, no tools, tests, server or HTTP.
set(BUILD_SHARED_LIBS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP       OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL         OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE        OFF CACHE BOOL "" FORCE)
set(GGML_CPU_KLEIDIAI     OFF CACHE BOOL "" FORCE)  # would download extra code at build time

if(ANDROID_ABI STREQUAL "arm64-v8a")
    # Snapdragon 8 Elite Gen 5 (S26 Ultra) has dotprod, i8mm and fp16.
    set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod+i8mm+fp16" CACHE STRING "" FORCE)
endif()

add_subdirectory(${LLAMA_SRC} llama-build)

add_library(nurture_llm SHARED nurture_llm.cpp)
target_include_directories(nurture_llm PRIVATE ${LLAMA_SRC}/include ${LLAMA_SRC}/ggml/include)
target_link_libraries(nurture_llm PRIVATE llama ggml)
if(ANDROID)
    target_link_libraries(nurture_llm PRIVATE android log)
endif()
