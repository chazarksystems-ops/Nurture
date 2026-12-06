// JNI bridge between the Kotlin creature and llama.cpp.
//
// Deliberately small: load a model, apply its chat template, generate one
// short burst of text, and load or clear a LoRA adapter. Every burst starts
// from a clean context, because pt1 thinks in short, separate bursts and
// keeps its long-term memory outside the model.

#include <jni.h>

#include <cstring>
#include <string>
#include <vector>

#include "llama.h"

#ifdef __ANDROID__
#include <android/log.h>
#define LOG_TAG "NurtureLlm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)
#else
#include <cstdio>
#define LOGI(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#define LOGE(...) (fprintf(stderr, __VA_ARGS__), fputc('\n', stderr))
#endif

namespace {

struct Session {
    llama_model *        model   = nullptr;
    llama_context *      ctx     = nullptr;
    const llama_vocab *  vocab   = nullptr;
    llama_adapter_lora * adapter = nullptr;
    float                adapter_scale = 1.0f;
};

void llama_log_to_android(ggml_log_level level, const char * text, void *) {
    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", text);
    } else if (level == GGML_LOG_LEVEL_WARN || level == GGML_LOG_LEVEL_INFO) {
        LOGI("%s", text);
    }
}

std::string to_std(JNIEnv * env, jstring s) {
    if (s == nullptr) return {};
    // Read as UTF-16 and convert, so emoji and other 4-byte characters survive.
    const jsize len = env->GetStringLength(s);
    const jchar * chars = env->GetStringChars(s, nullptr);
    std::string out;
    out.reserve(len);
    for (jsize i = 0; i < len; ++i) {
        uint32_t cp = chars[i];
        if (cp >= 0xD800 && cp <= 0xDBFF && i + 1 < len) {
            const uint32_t lo = chars[i + 1];
            if (lo >= 0xDC00 && lo <= 0xDFFF) {
                cp = 0x10000 + ((cp - 0xD800) << 10) + (lo - 0xDC00);
                ++i;
            }
        }
        if (cp < 0x80) {
            out += static_cast<char>(cp);
        } else if (cp < 0x800) {
            out += static_cast<char>(0xC0 | (cp >> 6));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        } else if (cp < 0x10000) {
            out += static_cast<char>(0xE0 | (cp >> 12));
            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        } else {
            out += static_cast<char>(0xF0 | (cp >> 18));
            out += static_cast<char>(0x80 | ((cp >> 12) & 0x3F));
            out += static_cast<char>(0x80 | ((cp >> 6) & 0x3F));
            out += static_cast<char>(0x80 | (cp & 0x3F));
        }
    }
    env->ReleaseStringChars(s, chars);
    return out;
}

jbyteArray to_bytes(JNIEnv * env, const std::string & s) {
    jbyteArray arr = env->NewByteArray(static_cast<jsize>(s.size()));
    env->SetByteArrayRegion(arr, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte *>(s.data()));
    return arr;
}

// Length of the longest prefix of s that does not end inside a UTF-8 sequence.
size_t complete_utf8_prefix(const std::string & s) {
    const size_t n = s.size();
    for (size_t back = 1; back <= 4 && back <= n; ++back) {
        const unsigned char c = static_cast<unsigned char>(s[n - back]);
        if ((c & 0xC0) == 0x80) continue;           // continuation byte, keep looking
        size_t need = 1;
        if      ((c & 0xE0) == 0xC0) need = 2;
        else if ((c & 0xF0) == 0xE0) need = 3;
        else if ((c & 0xF8) == 0xF0) need = 4;
        return back >= need ? n : n - back;
    }
    return n;
}

// Decode tokens [0, n) in chunks of the context's batch size, starting at pos_0.
bool decode_tokens(llama_context * ctx, llama_batch_ext * batch, const llama_token * toks, int32_t n, llama_pos pos_0) {
    const int32_t n_batch = static_cast<int32_t>(llama_n_batch(ctx));
    for (int32_t start = 0; start < n; start += n_batch) {
        const int32_t count = std::min(n_batch, n - start);
        llama_batch_ext_clear(batch);
        for (int32_t i = 0; i < count; ++i) {
            const int32_t idx = llama_batch_ext_add_token(batch, 0, toks[start + i]);
            if (idx < 0) return false;
            const llama_pos pos = pos_0 + start + i;
            llama_batch_ext_set_pos(batch, idx, &pos);
        }
        llama_batch_ext_set_output_logits(batch, count - 1, true);
        if (llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) return false;
    }
    return true;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeInit(JNIEnv *, jobject) {
    llama_log_set(llama_log_to_android, nullptr);
    llama_backend_init();
}

JNIEXPORT jstring JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeSystemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

JNIEXPORT jlong JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeLoad(JNIEnv * env, jobject, jstring jpath, jint n_ctx, jint n_threads) {
    const std::string path = to_std(env, jpath);

    llama_model_params mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;   // CPU only in pt1: leaves the GPU to the screen
    llama_model * model = llama_model_load_from_file(path.c_str(), mparams);
    if (model == nullptr) {
        LOGE("could not load model from %s", path.c_str());
        return 0;
    }

    llama_context_params cparams = llama_context_default_params();
    cparams.n_ctx           = static_cast<uint32_t>(n_ctx);
    cparams.n_batch         = 512;
    cparams.n_threads       = n_threads;
    cparams.n_threads_batch = n_threads;
    llama_context * ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr) {
        LOGE("could not create context");
        llama_model_free(model);
        return 0;
    }

    auto * s = new Session();
    s->model = model;
    s->ctx   = ctx;
    s->vocab = llama_model_get_vocab(model);
    LOGI("model loaded: %s", path.c_str());
    return reinterpret_cast<jlong>(s);
}

JNIEXPORT void JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return;
    if (s->ctx)   llama_free(s->ctx);
    if (s->model) llama_model_free(s->model);   // also frees any adapters
    delete s;
}

// Apply the model's own chat template to (role, content) pairs.
// Returns UTF-8 bytes, or null on failure.
JNIEXPORT jbyteArray JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeApplyTemplate(
        JNIEnv * env, jobject, jlong handle, jobjectArray jroles, jobjectArray jcontents, jboolean add_assistant) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return nullptr;

    const jsize n = env->GetArrayLength(jroles);
    std::vector<std::string> roles(n), contents(n);
    std::vector<llama_chat_message> msgs(n);
    for (jsize i = 0; i < n; ++i) {
        roles[i]    = to_std(env, static_cast<jstring>(env->GetObjectArrayElement(jroles, i)));
        contents[i] = to_std(env, static_cast<jstring>(env->GetObjectArrayElement(jcontents, i)));
    }
    for (jsize i = 0; i < n; ++i) {
        msgs[i] = { roles[i].c_str(), contents[i].c_str() };
    }

    const char * tmpl = llama_model_chat_template(s->model, nullptr);
    if (tmpl == nullptr) tmpl = "chatml";   // Qwen models use ChatML

    std::vector<char> buf(4096);
    int32_t len = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), add_assistant, buf.data(), buf.size());
    if (len < 0) {
        // Template not recognised by llama.cpp's built-in list: fall back to ChatML.
        len = llama_chat_apply_template("chatml", msgs.data(), msgs.size(), add_assistant, buf.data(), buf.size());
    }
    if (len < 0) return nullptr;
    if (static_cast<size_t>(len) > buf.size()) {
        buf.resize(len);
        len = llama_chat_apply_template(tmpl, msgs.data(), msgs.size(), add_assistant, buf.data(), buf.size());
        if (len < 0) {
            len = llama_chat_apply_template("chatml", msgs.data(), msgs.size(), add_assistant, buf.data(), buf.size());
        }
        if (len < 0) return nullptr;
    }
    return to_bytes(env, std::string(buf.data(), len));
}

// Generate up to max_tokens from a fully formatted prompt, optionally held to a GBNF grammar.
// Calls callback.onPiece(byte[]) with complete UTF-8 pieces; returning false stops early.
// Returns the number of tokens generated, or a negative number on error.
JNIEXPORT jint JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeGenerate(
        JNIEnv * env, jobject, jlong handle, jstring jprompt, jint max_tokens,
        jfloat temp, jfloat top_p, jint seed, jstring jgrammar, jobject callback) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return -1;

    jclass cb_class = env->GetObjectClass(callback);
    jmethodID on_piece = env->GetMethodID(cb_class, "onPiece", "([B)Z");
    if (on_piece == nullptr) return -2;

    const std::string prompt = to_std(env, jprompt);

    // Fresh start for every burst.
    llama_memory_clear(llama_get_memory(s->ctx), true);

    const int32_t n_prompt = -llama_tokenize(s->vocab, prompt.c_str(), prompt.size(), nullptr, 0, true, true);
    std::vector<llama_token> toks(n_prompt);
    if (llama_tokenize(s->vocab, prompt.c_str(), prompt.size(), toks.data(), toks.size(), true, true) < 0) {
        return -3;
    }
    const int32_t n_ctx = static_cast<int32_t>(llama_n_ctx(s->ctx));
    if (n_prompt + max_tokens > n_ctx) {
        // Keep the newest part of the prompt (the end holds the assistant turn).
        const int32_t keep = n_ctx - max_tokens;
        if (keep <= 0) return -4;
        toks.erase(toks.begin(), toks.end() - keep);
    }

    llama_batch_ext * batch = llama_batch_ext_init(s->ctx);
    if (!decode_tokens(s->ctx, batch, toks.data(), static_cast<int32_t>(toks.size()), 0)) {
        llama_batch_ext_free(batch);
        return -5;
    }

    llama_sampler * smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    // Optional GBNF grammar: the creature's speech is held to short lowercase fragments.
    const std::string grammar = to_std(env, jgrammar);
    if (!grammar.empty()) {
        llama_sampler * g = llama_sampler_init_grammar(s->vocab, grammar.c_str(), "root");
        if (g != nullptr) {
            llama_sampler_chain_add(smpl, g);
        } else {
            LOGE("grammar did not parse, generating without it");
        }
    }
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(llama_vocab_n_tokens(s->vocab), 64, 1.1f, 0.0f, 0.0f));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(top_p, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(temp));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(static_cast<uint32_t>(seed)));

    llama_pos pos = static_cast<llama_pos>(toks.size());
    std::string pending;
    int32_t generated = 0;
    bool keep_going = true;

    while (generated < max_tokens && keep_going) {
        const llama_token tok = llama_sampler_sample(smpl, s->ctx, -1);
        if (llama_vocab_is_eog(s->vocab, tok)) break;

        char piece[256];
        const int n = llama_token_to_piece(s->vocab, tok, piece, sizeof(piece), 0, false);
        if (n > 0) pending.append(piece, n);
        ++generated;

        const size_t ready = complete_utf8_prefix(pending);
        if (ready > 0) {
            jbyteArray arr = to_bytes(env, pending.substr(0, ready));
            keep_going = env->CallBooleanMethod(callback, on_piece, arr) == JNI_TRUE;
            env->DeleteLocalRef(arr);
            pending.erase(0, ready);
            if (env->ExceptionCheck()) { keep_going = false; }
        }
        if (!keep_going || generated >= max_tokens) break;

        if (!decode_tokens(s->ctx, batch, &tok, 1, pos)) {
            generated = -6;
            break;
        }
        ++pos;
    }

    llama_sampler_free(smpl);
    llama_batch_ext_free(batch);
    return generated;
}

JNIEXPORT jboolean JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeLoadAdapter(JNIEnv * env, jobject, jlong handle, jstring jpath, jfloat scale) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s == nullptr) return JNI_FALSE;
    const std::string path = to_std(env, jpath);
    llama_adapter_lora * adapter = llama_adapter_lora_init(s->model, path.c_str());
    if (adapter == nullptr) {
        LOGE("could not load adapter %s", path.c_str());
        return JNI_FALSE;
    }
    float sc = scale;
    if (llama_set_adapters_lora(s->ctx, &adapter, 1, &sc) != 0) {
        llama_adapter_lora_free(adapter);
        return JNI_FALSE;
    }
    if (s->adapter) llama_adapter_lora_free(s->adapter);
    s->adapter = adapter;
    s->adapter_scale = scale;
    LOGI("adapter loaded: %s (scale %.2f)", path.c_str(), scale);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_dev_nurture_pt1_brain_NativeLlama_nativeClearAdapter(JNIEnv *, jobject, jlong handle) {
    auto * s = reinterpret_cast<Session *>(handle);
    if (s == nullptr || s->adapter == nullptr) return;
    llama_set_adapters_lora(s->ctx, nullptr, 0, nullptr);
    llama_adapter_lora_free(s->adapter);
    s->adapter = nullptr;
}

} // extern "C"
