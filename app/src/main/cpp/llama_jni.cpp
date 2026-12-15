#include <jni.h>
#include <android/log.h>
#include "llama.h"
#include "ggml.h"
#include "mtmd.h"

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>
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
constexpr int ERR_VISION_UNAVAILABLE = -6;
constexpr int ERR_IMAGE_PREPROCESS = -7;

std::once_flag g_backend_init_once;

struct JarvisLlamaHandle {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    llama_sampler* sampler = nullptr;
    mtmd_context* mtmd = nullptr;
    std::mutex exec_mutex;
    std::atomic<bool> cancel_requested{false};
    std::atomic<bool> unloaded{false};
};

std::mutex g_handles_mutex;
std::unordered_map<jlong, std::shared_ptr<JarvisLlamaHandle>> g_handles;
std::atomic<jlong> g_next_handle_id{1};

std::shared_ptr<JarvisLlamaHandle> lookup_handle(jlong handle_id) {
    if (handle_id <= 0L) return nullptr;
    std::lock_guard<std::mutex> lock(g_handles_mutex);
    auto it = g_handles.find(handle_id);
    if (it == g_handles.end()) return nullptr;
    return it->second;
}

ggml_type parse_kv_type(const char* kv_str) {
    if (kv_str == nullptr) return GGML_TYPE_Q8_0;
    if (std::strcmp(kv_str, "FP16") == 0) return GGML_TYPE_F16;
    if (std::strcmp(kv_str, "Q4_0") == 0) return GGML_TYPE_Q4_0;
    return GGML_TYPE_Q8_0;
}

size_t count_mtmd_chunks_tokens(const mtmd_input_chunks* chunks) {
    size_t total = 0;
    const size_t n_chunks = mtmd_input_chunks_size(chunks);
    for (size_t i = 0; i < n_chunks; i++) {
        const mtmd_input_chunk* chunk = mtmd_input_chunks_get(chunks, i);
        if (chunk == nullptr) continue;
        const auto type = mtmd_input_chunk_get_type(chunk);
        if (type == MTMD_INPUT_CHUNK_TYPE_TEXT) {
            size_t n_text = 0;
            mtmd_input_chunk_get_tokens_text(chunk, &n_text);
            total += n_text;
        } else if (type == MTMD_INPUT_CHUNK_TYPE_IMAGE) {
            const mtmd_image_tokens* img = mtmd_input_chunk_get_tokens_image(chunk);
            if (img != nullptr) {
                total += mtmd_image_tokens_get_n_tokens(img);
            }
        }
    }
    return total;
}

struct SafeEmbdBatch {
    int n_pos_per_embd;
    int n_mmproj_embd;
    std::vector<llama_pos> pos;
    std::vector<llama_pos> pos_view;
    std::vector<int32_t> n_seq_id;
    std::vector<llama_seq_id> seq_id_0;
    std::vector<llama_seq_id*> seq_ids;
    std::vector<int8_t> logits;
    llama_batch batch;

    SafeEmbdBatch(float* embd, int32_t n_tokens, int n_pos_per_embd, int n_mmproj_embd)
        : n_pos_per_embd(n_pos_per_embd), n_mmproj_embd(n_mmproj_embd) {
        pos.resize(static_cast<size_t>(n_tokens) * n_pos_per_embd);
        n_seq_id.resize(static_cast<size_t>(n_tokens));
        seq_ids.resize(static_cast<size_t>(n_tokens) + 1);
        logits.resize(static_cast<size_t>(n_tokens));
        seq_id_0.resize(1);
        seq_ids[static_cast<size_t>(n_tokens)] = nullptr;
        batch = {
            n_tokens,
            nullptr,
            embd,
            pos.data(),
            n_seq_id.data(),
            seq_ids.data(),
            logits.data(),
        };
    }

    void set_position_normal(llama_pos pos_0, llama_seq_id seq_id) {
        seq_id_0[0] = seq_id;
        for (int i = 0; i < batch.n_tokens; i++) {
            batch.pos[i] = pos_0 + i;
            batch.n_seq_id[i] = 1;
            batch.seq_id[i] = seq_id_0.data();
            batch.logits[i] = 0;
        }
    }

    void set_position_mrope(llama_pos pos_0, int nx, int ny, llama_seq_id seq_id) {
        seq_id_0[0] = seq_id;
        for (int y = 0; y < ny; y++) {
            for (int x = 0; x < nx; x++) {
                const int i = y * nx + x;
                pos[i] = pos_0;
                pos[i + batch.n_tokens] = pos_0 + y;
                pos[i + batch.n_tokens * 2] = pos_0 + x;
                pos[i + batch.n_tokens * 3] = 0;
            }
        }
        for (int i = 0; i < batch.n_tokens; i++) {
            batch.n_seq_id[i] = 1;
            batch.seq_id[i] = seq_id_0.data();
            batch.logits[i] = 0;
        }
    }

    llama_batch view(int offset, int n_tokens) {
        llama_pos* pos_ptr = nullptr;
        if (n_pos_per_embd > 1) {
            pos_view.clear();
            pos_view.reserve(static_cast<size_t>(n_tokens) * n_pos_per_embd);
            for (int i = 0; i < n_pos_per_embd; i++) {
                const size_t src_idx = static_cast<size_t>(i) * batch.n_tokens + offset;
                pos_view.insert(pos_view.end(), pos.data() + src_idx, pos.data() + src_idx + n_tokens);
            }
            pos_ptr = pos_view.data();
        } else {
            pos_ptr = pos.data() + offset;
        }
        return {
            n_tokens,
            nullptr,
            batch.embd + static_cast<size_t>(offset) * n_mmproj_embd,
            pos_ptr,
            batch.n_seq_id + offset,
            batch.seq_id + offset,
            batch.logits + offset,
        };
    }
};

// Bounds-safe replacement for mtmd_helper_eval_chunks (avoids upstream b5400 text_batch index overflow).
int eval_mtmd_chunks_safe(
    JarvisLlamaHandle* handle,
    const mtmd_input_chunks* chunks,
    int32_t n_batch,
    llama_pos* out_n_past
) {
    llama_pos n_past = 0;
    const size_t n_chunks = mtmd_input_chunks_size(chunks);
    const int n_mmproj_embd = llama_model_n_embd(handle->model);
    const bool use_mrope = mtmd_decode_use_mrope(handle->mtmd);
    const bool use_non_causal = mtmd_decode_use_non_causal(handle->mtmd);
    const int n_pos_per_embd = use_mrope ? 4 : 1;

    llama_batch text_batch = llama_batch_init(n_batch, 0, 1);

    for (size_t c = 0; c < n_chunks; c++) {
        if (handle->unloaded.load()) {
            llama_batch_free(text_batch);
            return ERR_INVALID_HANDLE;
        }
        if (handle->cancel_requested.exchange(false)) {
            llama_batch_free(text_batch);
            return ERR_CANCELLED;
        }

        const mtmd_input_chunk* chunk = mtmd_input_chunks_get(chunks, c);
        if (chunk == nullptr) continue;
        const bool is_last_chunk = (c + 1 == n_chunks);
        const auto type = mtmd_input_chunk_get_type(chunk);

        if (type == MTMD_INPUT_CHUNK_TYPE_TEXT) {
            size_t n_tokens = 0;
            const llama_token* tokens = mtmd_input_chunk_get_tokens_text(chunk, &n_tokens);
            size_t idx = 0;
            while (idx < n_tokens) {
                if (handle->unloaded.load()) {
                    llama_batch_free(text_batch);
                    return ERR_INVALID_HANDLE;
                }
                if (handle->cancel_requested.exchange(false)) {
                    llama_batch_free(text_batch);
                    return ERR_CANCELLED;
                }
                text_batch.n_tokens = 0;
                while (idx < n_tokens && text_batch.n_tokens < n_batch) {
                    const int32_t slot = text_batch.n_tokens;
                    text_batch.token[slot] = tokens[idx];
                    text_batch.pos[slot] = n_past++;
                    text_batch.n_seq_id[slot] = 1;
                    text_batch.seq_id[slot][0] = 0;
                    text_batch.logits[slot] = 0;
                    text_batch.n_tokens++;
                    idx++;
                }
                if (is_last_chunk && idx == n_tokens && text_batch.n_tokens > 0) {
                    text_batch.logits[text_batch.n_tokens - 1] = 1;
                }
                if (llama_decode(handle->ctx, text_batch) != 0) {
                    llama_batch_free(text_batch);
                    return ERR_DECODE_FAILED;
                }
            }
        } else if (type == MTMD_INPUT_CHUNK_TYPE_IMAGE) {
            const mtmd_image_tokens* image_tokens = mtmd_input_chunk_get_tokens_image(chunk);
            if (image_tokens == nullptr) {
                llama_batch_free(text_batch);
                return ERR_IMAGE_PREPROCESS;
            }
            if (mtmd_encode(handle->mtmd, image_tokens) != 0) {
                llama_batch_free(text_batch);
                return ERR_IMAGE_PREPROCESS;
            }
            float* encoded = mtmd_get_output_embd(handle->mtmd);
            if (encoded == nullptr) {
                llama_batch_free(text_batch);
                return ERR_IMAGE_PREPROCESS;
            }
            const int32_t n_img_tokens = static_cast<int32_t>(mtmd_image_tokens_get_n_tokens(image_tokens));
            SafeEmbdBatch embd_batch(encoded, n_img_tokens, n_pos_per_embd, n_mmproj_embd);
            if (use_mrope) {
                embd_batch.set_position_mrope(
                    n_past,
                    static_cast<int>(mtmd_image_tokens_get_nx(image_tokens)),
                    static_cast<int>(mtmd_image_tokens_get_ny(image_tokens)),
                    0
                );
            } else {
                embd_batch.set_position_normal(n_past, 0);
            }

            if (use_non_causal) {
                llama_set_causal_attn(handle->ctx, false);
            }
            for (int32_t offset = 0; offset < n_img_tokens; offset += n_batch) {
                if (handle->unloaded.load() || handle->cancel_requested.exchange(false)) {
                    if (use_non_causal) llama_set_causal_attn(handle->ctx, true);
                    llama_batch_free(text_batch);
                    return handle->unloaded.load() ? ERR_INVALID_HANDLE : ERR_CANCELLED;
                }
                const int32_t count = std::min(n_batch, n_img_tokens - offset);
                llama_batch sub = embd_batch.view(offset, count);
                if (is_last_chunk && (offset + count) == n_img_tokens && sub.n_tokens > 0) {
                    sub.logits[sub.n_tokens - 1] = 1;
                }
                if (llama_decode(handle->ctx, sub) != 0) {
                    if (use_non_causal) llama_set_causal_attn(handle->ctx, true);
                    llama_batch_free(text_batch);
                    return ERR_DECODE_FAILED;
                }
            }
            if (use_non_causal) {
                llama_set_causal_attn(handle->ctx, true);
            }
            n_past += mtmd_image_tokens_get_n_pos(image_tokens);
        }
    }

    llama_batch_free(text_batch);
    *out_n_past = n_past;
    return ERR_NONE;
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
    // llama.cpp b5400 refuses a quantized V cache unless flash attention is on.
    cparams.flash_attn = ggml_is_quantized(cparams.type_v);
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

    auto handle = std::make_shared<JarvisLlamaHandle>();
    handle->model = model;
    handle->ctx = ctx;
    handle->sampler = sampler;
    const jlong handle_id = g_next_handle_id.fetch_add(1);
    {
        std::lock_guard<std::mutex> lock(g_handles_mutex);
        g_handles[handle_id] = std::move(handle);
    }
    LOGI("Loaded GGUF model: n_ctx=%u n_threads=%d", safe_ctx, safe_threads);
    return handle_id;
}

JNIEXPORT jint JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeStartCompletion(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle_ptr,
    jbyteArray prompt_bytes,
    jint max_tokens,
    jobject callback
) {
    if (handle_ptr == 0L || prompt_bytes == nullptr || callback == nullptr) {
        return ERR_INVALID_HANDLE;
    }
    auto handle = lookup_handle(handle_ptr);
    if (!handle) {
        return ERR_INVALID_HANDLE;
    }
    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->unloaded.load() || handle->model == nullptr || handle->ctx == nullptr || handle->sampler == nullptr) {
        return ERR_INVALID_HANDLE;
    }
    // Preserve any cancellation requested before this queued task started executing.
    if (handle->cancel_requested.exchange(false)) {
        return ERR_CANCELLED;
    }

    const jsize prompt_len = env->GetArrayLength(prompt_bytes);
    if (prompt_len <= 0) return ERR_TOKENIZE_FAILED;
    std::string prompt(static_cast<size_t>(prompt_len), '\0');
    env->GetByteArrayRegion(
        prompt_bytes,
        0,
        prompt_len,
        reinterpret_cast<jbyte*>(&prompt[0])
    );
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return ERR_TOKENIZE_FAILED;
    }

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

    // Decode the prompt in chunks: llama_decode asserts n_tokens <= n_batch.
    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(handle->ctx));
    for (int32_t offset = 0; offset < n_prompt; offset += n_batch) {
        if (handle->unloaded.load()) {
            return ERR_INVALID_HANDLE;
        }
        if (handle->cancel_requested.exchange(false)) {
            return ERR_CANCELLED;
        }
        const int32_t chunk = (n_prompt - offset) < n_batch ? (n_prompt - offset) : n_batch;
        llama_batch batch = llama_batch_get_one(tokens.data() + offset, chunk);
        if (llama_decode(handle->ctx, batch) != 0) {
            return ERR_DECODE_FAILED;
        }
    }

    bool first_token = true;
    int generated = 0;
    const int32_t max_new = max_tokens > 0 ? max_tokens : 256;
    while (generated < max_new && (n_prompt + generated) < ctx_capacity) {
        if (handle->unloaded.load()) {
            return ERR_INVALID_HANDLE;
        }
        if (handle->cancel_requested.exchange(false)) {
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
    auto handle = lookup_handle(handle_ptr);
    if (!handle) return;
    handle->cancel_requested.store(true);
}

JNIEXPORT void JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeUnloadModel(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle_ptr
) {
    std::shared_ptr<JarvisLlamaHandle> handle;
    {
        std::lock_guard<std::mutex> lock(g_handles_mutex);
        auto it = g_handles.find(handle_ptr);
        if (it == g_handles.end()) return;
        handle = std::move(it->second);
        g_handles.erase(it);
        handle->unloaded.store(true);
        handle->cancel_requested.store(true);
    }
    std::lock_guard<std::mutex> exec_lock(handle->exec_mutex);
    if (handle->mtmd) mtmd_free(handle->mtmd);
    if (handle->sampler) llama_sampler_free(handle->sampler);
    if (handle->ctx) llama_free(handle->ctx);
    if (handle->model) llama_model_free(handle->model);
    handle->mtmd = nullptr;
    handle->sampler = nullptr;
    handle->ctx = nullptr;
    handle->model = nullptr;
}

JNIEXPORT jboolean JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeLoadVisionProjector(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle_ptr,
    jstring mmproj_path,
    jint n_threads
) {
    if (handle_ptr == 0L || mmproj_path == nullptr) return JNI_FALSE;
    auto handle = lookup_handle(handle_ptr);
    if (!handle) return JNI_FALSE;

    const char* path_c = env->GetStringUTFChars(mmproj_path, nullptr);
    if (path_c == nullptr) return JNI_FALSE;

    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->unloaded.load() || handle->model == nullptr) {
        env->ReleaseStringUTFChars(mmproj_path, path_c);
        return JNI_FALSE;
    }

    if (handle->mtmd != nullptr) {
        mtmd_free(handle->mtmd);
        handle->mtmd = nullptr;
    }

    mtmd_context_params mparams = mtmd_context_params_default();
    mparams.use_gpu = false; // Baseline CPU arm64-v8a
    mparams.print_timings = false;
    mparams.n_threads = n_threads < 1 ? 1 : (n_threads > 4 ? 4 : n_threads);
    mparams.verbosity = GGML_LOG_LEVEL_ERROR;
    mparams.image_marker = MTMD_DEFAULT_IMAGE_MARKER;

    mtmd_context* mtmd_ctx = mtmd_init_from_file(path_c, handle->model, mparams);
    env->ReleaseStringUTFChars(mmproj_path, path_c);

    if (mtmd_ctx == nullptr) {
        LOGE("mtmd_init_from_file failed");
        return JNI_FALSE;
    }
    handle->mtmd = mtmd_ctx;
    LOGI("Loaded vision projector (mmproj) with n_threads=%d", mparams.n_threads);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeUnloadVisionProjector(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle_ptr
) {
    auto handle = lookup_handle(handle_ptr);
    if (!handle) return;
    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->mtmd != nullptr) {
        mtmd_free(handle->mtmd);
        handle->mtmd = nullptr;
        LOGI("Unloaded vision projector (mmproj)");
    }
}

JNIEXPORT jboolean JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeHasVisionProjector(
    JNIEnv* /* env */,
    jobject /* thiz */,
    jlong handle_ptr
) {
    auto handle = lookup_handle(handle_ptr);
    if (!handle) return JNI_FALSE;
    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    return (handle->mtmd != nullptr && !handle->unloaded.load()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeStartVisionCompletion(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle_ptr,
    jbyteArray prompt_bytes,
    jbyteArray rgb_bytes,
    jint width,
    jint height,
    jint max_tokens,
    jobject callback
) {
    if (handle_ptr == 0L || prompt_bytes == nullptr || rgb_bytes == nullptr || callback == nullptr) {
        return ERR_INVALID_HANDLE;
    }
    if (width <= 0 || height <= 0 || width > 4096 || height > 4096) {
        return ERR_IMAGE_PREPROCESS;
    }
    const size_t expected_rgb_len = static_cast<size_t>(width) * static_cast<size_t>(height) * 3u;
    const jsize actual_rgb_len = env->GetArrayLength(rgb_bytes);
    if (actual_rgb_len <= 0 || static_cast<size_t>(actual_rgb_len) != expected_rgb_len) {
        return ERR_IMAGE_PREPROCESS;
    }

    auto handle = lookup_handle(handle_ptr);
    if (!handle) return ERR_INVALID_HANDLE;

    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->unloaded.load() || handle->model == nullptr || handle->ctx == nullptr || handle->sampler == nullptr) {
        return ERR_INVALID_HANDLE;
    }
    if (handle->mtmd == nullptr) {
        return ERR_VISION_UNAVAILABLE;
    }
    if (handle->cancel_requested.exchange(false)) {
        return ERR_CANCELLED;
    }

    const jsize prompt_len = env->GetArrayLength(prompt_bytes);
    if (prompt_len <= 0) return ERR_TOKENIZE_FAILED;
    std::string prompt(static_cast<size_t>(prompt_len), '\0');
    env->GetByteArrayRegion(prompt_bytes, 0, prompt_len, reinterpret_cast<jbyte*>(&prompt[0]));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return ERR_TOKENIZE_FAILED;
    }

    std::vector<unsigned char> rgb(expected_rgb_len);
    env->GetByteArrayRegion(rgb_bytes, 0, static_cast<jsize>(expected_rgb_len), reinterpret_cast<jbyte*>(rgb.data()));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return ERR_IMAGE_PREPROCESS;
    }

    mtmd::bitmap bmp(mtmd_bitmap_init(static_cast<uint32_t>(width), static_cast<uint32_t>(height), rgb.data()));
    if (!bmp.ptr) {
        return ERR_IMAGE_PREPROCESS;
    }

    mtmd_input_text input_text{};
    input_text.text = prompt.c_str();
    input_text.add_special = true;
    input_text.parse_special = true;

    const mtmd_bitmap* bmp_arr[1] = { bmp.ptr.get() };
    mtmd::input_chunks chunks(mtmd_input_chunks_init());
    const int32_t tok_rc = mtmd_tokenize(handle->mtmd, chunks.ptr.get(), &input_text, bmp_arr, 1);
    if (tok_rc != 0) {
        LOGE("mtmd_tokenize failed with code %d", tok_rc);
        return tok_rc == 2 ? ERR_IMAGE_PREPROCESS : ERR_TOKENIZE_FAILED;
    }

    const size_t n_prompt_tokens = count_mtmd_chunks_tokens(chunks.ptr.get());
    const int32_t ctx_capacity = static_cast<int32_t>(llama_n_ctx(handle->ctx));
    if (n_prompt_tokens == 0) {
        return ERR_TOKENIZE_FAILED;
    }
    if (static_cast<int64_t>(n_prompt_tokens) >= static_cast<int64_t>(ctx_capacity)) {
        LOGE("Vision prompt tokens (%zu) exceed n_ctx (%d)", n_prompt_tokens, ctx_capacity);
        return ERR_PROMPT_TOO_LONG;
    }

    llama_kv_self_clear(handle->ctx);
    llama_sampler_reset(handle->sampler);

    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(handle->ctx));
    llama_pos n_past = 0;
    const int eval_rc = eval_mtmd_chunks_safe(handle.get(), chunks.ptr.get(), n_batch, &n_past);
    if (eval_rc != ERR_NONE) {
        return eval_rc;
    }

    const llama_vocab* vocab = llama_model_get_vocab(handle->model);
    if (vocab == nullptr) return ERR_TOKENIZE_FAILED;

    jclass cb_cls = env->GetObjectClass(callback);
    if (cb_cls == nullptr) return ERR_INVALID_HANDLE;
    jmethodID on_token_mid = env->GetMethodID(cb_cls, "onTokenBytes", "([BZ)V");
    env->DeleteLocalRef(cb_cls);
    if (on_token_mid == nullptr) return ERR_INVALID_HANDLE;

    llama_batch gen_batch = llama_batch_init(1, 0, 1);
    bool first_token = true;
    int generated = 0;
    const int32_t max_new = max_tokens > 0 ? max_tokens : 256;
    int rc = ERR_NONE;

    while (generated < max_new && (static_cast<int64_t>(n_prompt_tokens) + generated) < ctx_capacity) {
        if (handle->unloaded.load()) {
            rc = ERR_INVALID_HANDLE;
            break;
        }
        if (handle->cancel_requested.exchange(false)) {
            rc = ERR_CANCELLED;
            break;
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
            if (jbytes == nullptr) {
                rc = ERR_DECODE_FAILED;
                break;
            }
            env->SetByteArrayRegion(jbytes, 0, n_chars, reinterpret_cast<const jbyte*>(out_ptr));
            env->CallVoidMethod(callback, on_token_mid, jbytes, static_cast<jboolean>(first_token));
            env->DeleteLocalRef(jbytes);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                rc = ERR_CANCELLED;
                break;
            }
            first_token = false;
        }

        gen_batch.n_tokens = 1;
        gen_batch.token[0] = next_id;
        gen_batch.pos[0] = n_past++;
        gen_batch.n_seq_id[0] = 1;
        gen_batch.seq_id[0][0] = 0;
        gen_batch.logits[0] = 1;
        const int decode_rc = llama_decode(handle->ctx, gen_batch);
        if (decode_rc > 0) {
            break;
        } else if (decode_rc < 0) {
            rc = ERR_DECODE_FAILED;
            break;
        }
        generated++;
    }

    llama_batch_free(gen_batch);
    return rc;
}

JNIEXPORT jstring JNICALL
Java_com_example_runtime_LlamaCppBridge_nativeReadChatTemplate(
    JNIEnv* env,
    jobject /* thiz */,
    jlong handle_ptr
) {
    auto handle = lookup_handle(handle_ptr);
    if (!handle) return nullptr;
    std::lock_guard<std::mutex> lock(handle->exec_mutex);
    if (handle->unloaded.load() || handle->model == nullptr) return nullptr;
    const char* tmpl = llama_model_chat_template(handle->model, nullptr);
    return tmpl ? env->NewStringUTF(tmpl) : nullptr;
}

} // extern "C"
