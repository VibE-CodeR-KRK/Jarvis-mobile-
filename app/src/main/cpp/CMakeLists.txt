cmake_minimum_required(VERSION 3.22.1)
project(jarvis_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Expected pinned upstream submodule at <repo_root>/third_party/llama.cpp
# Pinned compatible tag: ggml-org/llama.cpp @ b5400 (Android NDK r27c + CMake 3.22.1+).
set(LLAMA_CPP_DIR "${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp")

if(NOT EXISTS "${LLAMA_CPP_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Missing third_party/llama.cpp submodule. Run: git submodule update --init --recursive")
endif()

set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_OPENCL OFF CACHE BOOL "" FORCE)
set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)

add_subdirectory("${LLAMA_CPP_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/llama_build" EXCLUDE_FROM_ALL)

add_library(jarvis_llama SHARED
    llama_jni.cpp
    "${LLAMA_CPP_DIR}/tools/mtmd/mtmd.cpp"
    "${LLAMA_CPP_DIR}/tools/mtmd/clip.cpp"
)

target_include_directories(jarvis_llama PRIVATE
    "${LLAMA_CPP_DIR}/include"
    "${LLAMA_CPP_DIR}/ggml/include"
    "${LLAMA_CPP_DIR}/tools/mtmd"
    "${LLAMA_CPP_DIR}/common"
)

if(NOT MSVC)
    set_source_files_properties(
        "${LLAMA_CPP_DIR}/tools/mtmd/clip.cpp"
        PROPERTIES COMPILE_OPTIONS "-Wno-cast-qual"
    )
endif()

find_library(LOG_LIB log)
find_library(ANDROID_LIB android)

target_link_libraries(jarvis_llama
    PRIVATE
        llama
        ggml
        ${LOG_LIB}
        ${ANDROID_LIB}
)

if(ANDROID)
    target_link_options(jarvis_llama PRIVATE "-Wl,-z,max-page-size=16384")
endif()

