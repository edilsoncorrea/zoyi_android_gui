#include "decoder.hpp"
#include <jni.h>

// Object[]{ long[] start,end pairs; int[] flags; String[] type,data,label triples; String[] notes; float[] thresholds }
extern "C" JNIEXPORT jobjectArray JNICALL
Java_app_zoyi_scope_core_Decoder_decode(JNIEnv *env, jobject, jint protocol, jfloatArray first, jfloatArray second, jdouble dt,
                                        jdouble t0, jfloatArray thresholds, jbooleanArray inverts, jdoubleArray options) {
    std::vector<app::Input> inputs;
    jfloat threshold[2];
    jboolean invert[2];
    env->GetFloatArrayRegion(thresholds, 0, 2, threshold);
    env->GetBooleanArrayRegion(inverts, 0, 2, invert);
    if (env->ExceptionCheck()) return nullptr;
    for (jfloatArray a : {first, second}) {
        if (!a) break;
        app::Input in;
        in.volts.resize(size_t(env->GetArrayLength(a)));
        env->GetFloatArrayRegion(a, 0, jsize(in.volts.size()), in.volts.data());
        in.threshold = threshold[inputs.size()];
        in.invert = invert[inputs.size()];
        inputs.push_back(std::move(in));
    }
    std::vector<double> values(size_t(env->GetArrayLength(options)));
    env->GetDoubleArrayRegion(options, 0, jsize(values.size()), values.data());

    dec::Result result;
    if (!app::decode(protocol, inputs, dt, t0, {values.data(), values.size()}, result)) return nullptr;

    const jsize n = jsize(result.events.size());
    std::vector<jlong> spans;
    std::vector<jint> flags;
    const jclass string = env->FindClass("java/lang/String");
    const jobjectArray texts = env->NewObjectArray(n * 3, string, nullptr);
    if (!texts) return nullptr;
    const auto put = [&](jobjectArray to, jsize at, const std::string &s) {
        const jstring j = env->NewStringUTF(s.c_str());
        env->SetObjectArrayElement(to, at, j);
        env->DeleteLocalRef(j);
    };
    for (jsize i = 0; i < n; ++i) {
        const dec::Event &e = result.events[size_t(i)];
        const dec::Text t = result.textOf(e);
        spans.push_back(e.start);
        spans.push_back(e.end);
        flags.push_back((e.flags & dec::ErrorFlags) ? 1 : 0);
        put(texts, 3 * i, t.type);
        put(texts, 3 * i + 1, t.data);
        put(texts, 3 * i + 2, t.label);
    }
    const jobjectArray notes = env->NewObjectArray(jsize(result.notes.size()), string, nullptr);
    for (jsize i = 0; i < jsize(result.notes.size()); ++i) put(notes, i, result.notes[size_t(i)]);
    const jlongArray spanArray = env->NewLongArray(2 * n);
    env->SetLongArrayRegion(spanArray, 0, 2 * n, spans.data());
    const jintArray flagArray = env->NewIntArray(n);
    env->SetIntArrayRegion(flagArray, 0, n, flags.data());
    const jfloatArray used = env->NewFloatArray(jsize(inputs.size()));
    for (jsize i = 0; i < jsize(inputs.size()); ++i) env->SetFloatArrayRegion(used, i, 1, &inputs[size_t(i)].threshold);

    const jobjectArray out = env->NewObjectArray(5, env->FindClass("java/lang/Object"), nullptr);
    env->SetObjectArrayElement(out, 0, spanArray);
    env->SetObjectArrayElement(out, 1, flagArray);
    env->SetObjectArrayElement(out, 2, texts);
    env->SetObjectArrayElement(out, 3, notes);
    env->SetObjectArrayElement(out, 4, used);
    return out;
}
