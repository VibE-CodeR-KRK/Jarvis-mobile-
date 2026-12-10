#include <jni.h>
#include <android/log.h>
#include "llama.h"
#include "ggml.h"

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#define LOG_TAG "JarvisLlamaJNI"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

namespace {

constexpr int ERR_NONE = 0;
constexpr int ERR_INVALID_HANDLE = -1;
constexpr int ERR_TOKENIZE_FAILED = -2;
constexpr int ERR_DECODE_FAILED = -3;
constexpr int ERR_CANCELLED = -4;
constexpr int ERR_PROMPT_TOO_LONG = -5;

std::once_flag g_backend_init_once;

struct JarvisLlamaHandle {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    llama_sampler* sampler = nullptr;
    std::mutex exec_mutex;
    std::atomic<bool> cancel_requested{false};
};

ggml_type parse_kv_type(const char* kv_str) {
    if (kv_str == nullptr) return GGML_TYPE_Q8_0;
    if (std::strcmp(kv_str, "FP16") == 0) return GGML_TYPE_F16;
    if (std::strcmp(kv_str, "Q4_0") == 0) return GGML_TYPE_Q4_0;
    return GGML_TYPE_Q8_0;
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeLoadModel(
    JNIEnv* env,
    jobject /* thiz */,
    jstring model_path,
    jint n_ctx,
    jint n_threads,
    jint n_batch,
    jstring kv_quant,
    jboolean use_mmap
) {
    if (model_path == nullptr) return 0L;
    const char* path_c = env->GetStringUTFChars(model_path, nullptr);
    if (path_c == nullptr) return 0L;

    const char* kv_c = kv_quant != nullptr ? env->GetStringUTFChars(kv_quant, nullptr) : nullptr;

    std::call_once(g_backend_init_once, []() {
        llama_backend_init();
    });

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0; // Baseline CPU arm64-v8a; Adreno GPU requires separate validation
    mparams.use_mmap = (use_mmap == JNI_TRUE);
    mparams.use_mlock = false; // Never pin multi-GB weights on 8 GB MIUI Android

    llama_model* model = llama_model_load_from_file(path_c, mparams);
    env->ReleaseStringUTFChars(model_path, path_c);

    if (!model) {
        if (kv_c != nullptr) env->ReleaseStringUTFChars(kv_quant, kv_c);
        LOGE("llama_model_load_from_file failed");
        return 0L;
    }

    const int safe_threads = n_threads < 1 ? 1 : (n_threads > 8 ? 8 : n_threads);
    const uint32_t safe_ctx = static_cast<uint32_t>(n_ctx < 256 ? 256 : n_ctx);
    const uint32_t safe_batch = static_cast<uint32_t>(n_batch < 32 ? 32 : n_batch);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = safe_ctx;
    cparams.n_batch = safe_batch;
    cparams.n_threads = safe_threads;
    cparams.n_threads_batch = safe_threads;
    cparams.type_k = parse_kv_type(kv_c);
    cparams.type_v = parse_kv_type(kv_c);
    if (kv_c != nullptr) env->ReleaseStringUTFChars(kv_quant, kv_c);

    llama_context* ctx = llama_init_from_model(model, cparams);
    if (!ctx) {
        llama_model_free(model);
        LOGE("llama_init_from_model failed");
        return 0L;
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* sampler = llama_sampler_chain_init(sparams);
    if (!sampler) {
        llama_free(ctx);
        llama_model_free(model);
        LOGE("llama_sampler_chain_init failed");
        return 0L;
    }
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.6f));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    auto* handle = new JarvisLlamaHandle();
    handle->model = model;
    handle->ctx = ctx;
    handle->sampler = sampler;
    LOGI("Loaded GGUF model: n_ctx=%u n_threads=%d", safe_ctx, safe_threads);
    return reinterpret_cast<jlong>(handle);
}

JNIEXPORT jint JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeStartCompletion(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle_ptr,
    jstring prompt_str,
    jint max_tokens,
    jobject callback
) {
    if (handle_ptr == 0L || prompt_str == nullptr || callback == nullptr) {
        return ERR_INVALID_HANDLE;
    }
    auto* handle = reinterpret_cast<JarvisLlamaHandle*>(handle_ptr);
    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->model == nullptr || handle->ctx == nullptr || handle->sampler == nullptr) {
        return ERR_INVALID_HANDLE;
    }
    handle->cancel_requested.store(false);

    const char* prompt_c = env->GetStringUTFChars(prompt_str, nullptr);
    if (prompt_c == nullptr) return ERR_TOKENIZE_FAILED;
    const std::string prompt(prompt_c);
    env->ReleaseStringUTFChars(prompt_str, prompt_c);

    const llama_vocab* vocab = llama_model_get_vocab(handle->model);
    if (vocab == nullptr) return ERR_TOKENIZE_FAILED;

    const int n_prompt = -llama_tokenize(
        vocab,
        prompt.c_str(),
        static_cast<int32_t>(prompt.size()),
        nullptr,
        0,
        true,
        true
    );
    if (n_prompt <= 0) {
        return ERR_TOKENIZE_FAILED;
    }

    const int32_t ctx_capacity = static_cast<int32_t>(llama_n_ctx(handle->ctx));
    if (n_prompt >= ctx_capacity) {
        LOGE("Prompt tokens (%d) exceed n_ctx (%d)", n_prompt, ctx_capacity);
        return ERR_PROMPT_TOO_LONG;
    }

    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(
            vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            tokens.data(),
            n_prompt,
            true,
            true
        ) < 0) {
        return ERR_TOKENIZE_FAILED;
    }

    // Pinned against ggml-org/llama.cpp b5400 (b5700+ replaced with llama_memory_clear(llama_get_memory(ctx), true)).
    llama_kv_self_clear(handle->ctx);
    llama_sampler_reset(handle->sampler);

    jclass cb_cls = env->GetObjectClass(callback);
    if (cb_cls == nullptr) return ERR_INVALID_HANDLE;
    jmethodID on_token_mid = env->GetMethodID(cb_cls, "onTokenBytes", "([BZ)V");
    env->DeleteLocalRef(cb_cls);
    if (on_token_mid == nullptr) return ERR_INVALID_HANDLE;

    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    if (llama_decode(handle->ctx, batch) != 0) {
        return ERR_DECODE_FAILED;
    }

    bool first_token = true;
    int generated = 0;
    const int32_t max_new = max_tokens > 0 ? max_tokens : 256;
    while (generated < max_new && (n_prompt + generated) < ctx_capacity) {
        if (handle->cancel_requested.load()) {
            return ERR_CANCELLED;
        }

        llama_token next_id = llama_sampler_sample(handle->sampler, handle->ctx, -1);
        if (llama_vocab_is_eog(vocab, next_id)) {
            break;
        }

        char stack_buf[256];
        std::vector<char> heap_buf;
        const char* out_ptr = stack_buf;
        int n_chars = llama_token_to_piece(vocab, next_id, stack_buf, sizeof(stack_buf), 0, true);
        if (n_chars < 0) {
            heap_buf.resize(static_cast<size_t>(-n_chars));
            n_chars = llama_token_to_piece(vocab, next_id, heap_buf.data(), static_cast<int32_t>(heap_buf.size()), 0, true);
            out_ptr = heap_buf.data();
        }
        if (n_chars > 0) {
            jbyteArray jbytes = env->NewByteArray(n_chars);
            if (jbytes == nullptr) return ERR_DECODE_FAILED;
            env->SetByteArrayRegion(jbytes, 0, n_chars, reinterpret_cast<const jbyte*>(out_ptr));
            env->CallVoidMethod(callback, on_token_mid, jbytes, static_cast<jboolean>(first_token));
            env->DeleteLocalRef(jbytes);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                return ERR_CANCELLED;
            }
            first_token = false;
        }

        llama_batch next_batch = llama_batch_get_one(&next_id, 1);
        const int decode_rc = llama_decode(handle->ctx, next_batch);
        if (decode_rc > 0) {
            // Context/KV slot exhausted; terminate generation cleanly.
            break;
        } else if (decode_rc < 0) {
            return ERR_DECODE_FAILED;
        }
        generated++;
    }

    return ERR_NONE;
}

JNIEXPORT void JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeRequestCancel(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle_ptr
) {
    if (handle_ptr == 0L) return;
    auto* handle = reinterpret_cast<JarvisLlamaHandle*>(handle_ptr);
    handle->cancel_requested.store(true);
}

JNIEXPORT void JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeUnloadModel(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle_ptr
) {
    if (handle_ptr == 0L) return;
    auto* handle = reinterpret_cast<JarvisLlamaHandle*>(handle_ptr);
    handle->cancel_requested.store(true);
    {
        std::lock_guard<std::mutex> lock(handle->exec_mutex);
        if (handle->sampler) llama_sampler_free(handle->sampler);
        if (handle->ctx) llama_free(handle->ctx);
        if (handle->model) llama_model_free(handle->model);
        handle->sampler = nullptr;
        handle->ctx = nullptr;
        handle->model = nullptr;
    }
    delete handle;
}

JNIEXPORT jstring JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeReadChatTemplate(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle_ptr
) {
    if (handle_ptr == 0L) return nullptr;
    auto* handle = reinterpret_cast<JarvisLlamaHandle*>(handle_ptr);
    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->model == nullptr) return nullptr;
    const char* tmpl = llama_model_chat_template(handle->model, nullptr);
    return tmpl ? env->NewStringUTF(tmpl) : nullptr;
}

} // extern "C"
