#include <jni.h>
#include <android/log.h>
#include "llama.h"
#include <atomic>
#include <string>
#include <vector>

#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, "HermesLlama", __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "HermesLlama", __VA_ARGS__)

struct LlamaHandle {
    llama_model* model = nullptr;
    const llama_vocab* vocab = nullptr;
    int n_ctx = 2048;
    int n_threads = 4;
    std::atomic<bool> cancel_requested{false};
};

extern "C" JNIEXPORT jlong JNICALL
Java_com_alam_hermeshybrid_engine_LlamaCppEngine_nativeLoadModel(
        JNIEnv* env, jobject /* thiz */, jstring jpath, jint nCtx, jint nThreads) {
    const char* path = env->GetStringUTFChars(jpath, nullptr);
    llama_backend_init();

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;

    llama_model* model = llama_model_load_from_file(path, mparams);
    env->ReleaseStringUTFChars(jpath, path);

    if (!model) {
        LOGE("Failed to load GGUF model");
        return 0L;
    }

    auto* handle = new LlamaHandle();
    handle->model = model;
    handle->vocab = llama_model_get_vocab(model);
    handle->n_ctx = nCtx > 0 ? nCtx : 2048;
    handle->n_threads = nThreads > 0 ? nThreads : 4;
    LOGI("Loaded GGUF model (n_ctx=%d, n_threads=%d)", handle->n_ctx, handle->n_threads);
    return reinterpret_cast<jlong>(handle);
}

extern "C" JNIEXPORT void JNICALL
Java_com_alam_hermeshybrid_engine_LlamaCppEngine_nativeCancel(
        JNIEnv* /* env */, jobject /* thiz */, jlong jhandle) {
    if (jhandle == 0L) return;
    auto* handle = reinterpret_cast<LlamaHandle*>(jhandle);
    handle->cancel_requested.store(true);
}

extern "C" JNIEXPORT void JNICALL
Java_com_alam_hermeshybrid_engine_LlamaCppEngine_nativeFreeModel(
        JNIEnv* /* env */, jobject /* thiz */, jlong jhandle) {
    if (jhandle == 0L) return;
    auto* handle = reinterpret_cast<LlamaHandle*>(jhandle);
    if (handle->model) {
        llama_model_free(handle->model);
    }
    delete handle;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_alam_hermeshybrid_engine_LlamaCppEngine_nativeGenerateStream(
        JNIEnv* env, jobject /* thiz */, jlong jhandle, jstring jprompt, jint maxTokens, jobject jcallback) {
    if (jhandle == 0L) {
        return env->NewStringUTF("Model error: GGUF model not loaded.");
    }
    auto* handle = reinterpret_cast<LlamaHandle*>(jhandle);
    handle->cancel_requested.store(false);

    const char* promptChars = env->GetStringUTFChars(jprompt, nullptr);
    std::string prompt(promptChars ? promptChars : "");
    env->ReleaseStringUTFChars(jprompt, promptChars);

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx = handle->n_ctx;
    cparams.n_batch = 512;
    cparams.n_threads = handle->n_threads;
    cparams.n_threads_batch = handle->n_threads;

    llama_context* ctx = llama_init_from_model(handle->model, cparams);
    if (!ctx) {
        return env->NewStringUTF("Model error: Failed to create llama_context.");
    }

    const int n_prompt = -llama_tokenize(handle->vocab, prompt.c_str(), prompt.size(), nullptr, 0, true, true);
    if (n_prompt <= 0) {
        llama_free(ctx);
        return env->NewStringUTF("Model error: Failed to tokenize prompt.");
    }

    std::vector<llama_token> prompt_tokens(n_prompt);
    if (llama_tokenize(handle->vocab, prompt.c_str(), prompt.size(), prompt_tokens.data(), prompt_tokens.size(), true, true) < 0) {
        llama_free(ctx);
        return env->NewStringUTF("Model error: Tokenization error.");
    }

    int max_ctx_prompt = handle->n_ctx - 128;
    if ((int)prompt_tokens.size() > max_ctx_prompt && max_ctx_prompt > 64) {
        prompt_tokens.erase(prompt_tokens.begin(), prompt_tokens.end() - max_ctx_prompt);
    }

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    llama_batch batch = llama_batch_get_one(prompt_tokens.data(), prompt_tokens.size());
    if (llama_decode(ctx, batch) != 0) {
        llama_sampler_free(smpl);
        llama_free(ctx);
        return env->NewStringUTF("Model error: llama_decode failed on prompt.");
    }

    jclass cbClass = env->GetObjectClass(jcallback);
    jmethodID onTokenMethod = env->GetMethodID(cbClass, "onToken", "(Ljava/lang/String;)V");

    std::string fullOutput;
    int n_cur = prompt_tokens.size();
    int limit = maxTokens > 0 ? maxTokens : 512;

    for (int i = 0; i < limit; ++i) {
        if (handle->cancel_requested.load()) {
            fullOutput += "\n\n*(Stopped)*";
            break;
        }
        if (n_cur >= handle->n_ctx - 4) break;

        llama_token new_token_id = llama_sampler_sample(smpl, ctx, -1);
        if (llama_vocab_is_eog(handle->vocab, new_token_id)) {
            break;
        }

        char buf[256];
        int n = llama_token_to_piece(handle->vocab, new_token_id, buf, sizeof(buf), 0, true);
        if (n > 0) {
            std::string piece(buf, n);
            fullOutput += piece;
            if (onTokenMethod) {
                jstring jpiece = env->NewStringUTF(piece.c_str());
                if (jpiece) {
                    env->CallVoidMethod(jcallback, onTokenMethod, jpiece);
                    env->DeleteLocalRef(jpiece);
                }
            }
        }

        batch = llama_batch_get_one(&new_token_id, 1);
        if (llama_decode(ctx, batch) != 0) {
            break;
        }
        n_cur++;
    }

    llama_sampler_free(smpl);
    llama_free(ctx);
    return env->NewStringUTF(fullOutput.c_str());
}
