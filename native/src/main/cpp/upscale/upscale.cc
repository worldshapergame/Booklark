// Making pictures larger with Real-ESRGAN's compact models (BSD-3-Clause) on ncnn (BSD-3-Clause, Tencent): on the
// phone's GPU through Vulkan when it has a usable one, else on its CPU. The Kotlin side (Upscaler in :vision) cuts a
// picture into overlapping tiles and hands them here one at a time.
#include <jni.h>

#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "datareader.h"
#include "gpu.h"
#include "net.h"

namespace {

struct Model {
  ncnn::Net net;
  std::string param;
  std::vector<unsigned char> weights;  // ncnn reads the weights from here, so it lives as long as the net
  bool gpu = false;
};

std::once_flag started;
int usable = -1;  // the GPU to use, or -1

// The phone's Vulkan GPU, once: none when there is no driver or it is a CPU pretending (SwiftShader, lavapipe), which
// is slower than ncnn's own CPU code.
void startGpu() {
  std::call_once(started, [] {
    if (ncnn::create_gpu_instance() != 0 || ncnn::get_gpu_count() == 0) return;
    int i = ncnn::get_default_gpu_index();
    if (ncnn::get_gpu_info(i).type() != 3) usable = i;
  });
}

void throwIo(JNIEnv* env, const std::string& message) {
  jclass io = env->FindClass("java/io/IOException");
  if (io != nullptr) env->ThrowNew(io, message.c_str());
}

Model* model(jlong handle) { return reinterpret_cast<Model*>(static_cast<intptr_t>(handle)); }

}  // namespace

extern "C" {

// The GPU pictures would be made larger on, or null when it is the CPU.
JNIEXPORT jstring JNICALL Java_com_brainiac_booklark_vision_Ncnn_gpu(JNIEnv* env, jclass) {
  startGpu();
  if (usable < 0) return nullptr;
  return env->NewStringUTF(ncnn::get_gpu_info(usable).device_name());
}

// Loads a model: [param] (ncnn's text) and [weights] (its .bin), on the GPU when [gpu] and there is one, with
// [threads] CPU threads. A handle to close, or 0 with an IOException.
JNIEXPORT jlong JNICALL Java_com_brainiac_booklark_vision_Ncnn_open(JNIEnv* env, jclass, jbyteArray param, jbyteArray weights,
                                                                    jboolean gpu, jint threads) {
  auto m = std::make_unique<Model>();
  jsize p = env->GetArrayLength(param), w = env->GetArrayLength(weights);
  m->param.resize(static_cast<size_t>(p));
  env->GetByteArrayRegion(param, 0, p, reinterpret_cast<jbyte*>(&m->param[0]));
  m->weights.resize(static_cast<size_t>(w));
  env->GetByteArrayRegion(weights, 0, w, reinterpret_cast<jbyte*>(m->weights.data()));
  m->net.opt.num_threads = threads < 1 ? 1 : threads;
  m->net.opt.lightmode = true;
  if (gpu) {
    startGpu();
    if (usable >= 0) {
      m->net.opt.use_vulkan_compute = true;
      m->net.set_vulkan_device(usable);
      m->gpu = true;
    }
  }
  if (m->net.load_param_mem(m->param.c_str()) != 0) {
    throwIo(env, "The picture model couldn't be read");
    return 0;
  }
  // read within the weights' bounds, every byte of them: a short or long file is refused, never read past
  const unsigned char* at = m->weights.data();
  ncnn::DataReaderFromMemory reader(at, m->weights.size());
  if (m->net.load_model(reader) != 0 || at != m->weights.data() + m->weights.size()) {
    throwIo(env, "The picture model's weights couldn't be read");
    return 0;
  }
  return static_cast<jlong>(reinterpret_cast<intptr_t>(m.release()));
}

JNIEXPORT jboolean JNICALL Java_com_brainiac_booklark_vision_Ncnn_onGpu(JNIEnv*, jclass, jlong handle) {
  return model(handle)->gpu ? JNI_TRUE : JNI_FALSE;
}

// Runs [handle] on [width]×[height] ARGB pixels (alpha ignored): the larger picture's ARGB pixels, opaque, its size
// the model's scale times the given one. Null with an IOException when it fails (out of memory on the GPU, say).
JNIEXPORT jintArray JNICALL Java_com_brainiac_booklark_vision_Ncnn_run(JNIEnv* env, jclass, jlong handle, jintArray argb,
                                                                       jint width, jint height) {
  Model* m = model(handle);
  const size_t n = static_cast<size_t>(width) * static_cast<size_t>(height);
  std::vector<jint> px(n);
  env->GetIntArrayRegion(argb, 0, static_cast<jsize>(n), px.data());
  ncnn::Mat in(width, height, 3);
  float* r = in.channel(0);
  float* g = in.channel(1);
  float* b = in.channel(2);
  for (size_t i = 0; i < n; i++) {
    const uint32_t c = static_cast<uint32_t>(px[i]);
    r[i] = static_cast<float>((c >> 16) & 255) / 255.f;
    g[i] = static_cast<float>((c >> 8) & 255) / 255.f;
    b[i] = static_cast<float>(c & 255) / 255.f;
  }
  ncnn::Mat out;
  {
    ncnn::Extractor ex = m->net.create_extractor();
    if (ex.input("in0", in) != 0 || ex.extract("out0", out) != 0 || out.empty() || out.c != 3) {
      throwIo(env, m->gpu ? "The GPU couldn't enhance the picture" : "The picture couldn't be enhanced");
      return nullptr;
    }
  }
  const size_t outN = static_cast<size_t>(out.w) * static_cast<size_t>(out.h);
  std::vector<jint> res(outN);
  const float* orr = out.channel(0);
  const float* og = out.channel(1);
  const float* ob = out.channel(2);
  auto level = [](float v) -> uint32_t {
    float x = v * 255.f + 0.5f;
    return x <= 0.f ? 0u : x >= 255.f ? 255u : static_cast<uint32_t>(x);
  };
  for (size_t i = 0; i < outN; i++) {
    res[i] = static_cast<jint>(0xFF000000u | level(orr[i]) << 16 | level(og[i]) << 8 | level(ob[i]));
  }
  jintArray result = env->NewIntArray(static_cast<jsize>(outN));
  if (result == nullptr) return nullptr;  // OutOfMemoryError pending
  env->SetIntArrayRegion(result, 0, static_cast<jsize>(outN), res.data());
  return result;
}

JNIEXPORT void JNICALL Java_com_brainiac_booklark_vision_Ncnn_close(JNIEnv*, jclass, jlong handle) {
  delete model(handle);
}

}  // extern "C"
