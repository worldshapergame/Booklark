// JNI for com.brainiac.booklark.translate.Bergamot: Bergamot's translator (see CMakeLists.txt) behind a few calls.
// Texts go both ways as UTF-8 bytes, several at a time separated by NUL (JNI's own strings are "modified" UTF-8,
// which spells letters beyond the BMP differently).
//
// This works as Bergamot's AsyncService does: worker threads, each with its own copy of every model's graph (a
// "replica"), take batches of sentences from one shared queue. But in AsyncService an error while translating (a
// damaged model, memory running out) escapes its thread and ends the app. Here the workers catch it, mark the model
// as having failed, and every translation waiting on that model is told why.
#include <jni.h>

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <exception>
#include <memory>
#include <mutex>
#include <optional>
#include <stdexcept>
#include <string>
#include <thread>
#include <unordered_map>
#include <utility>
#include <vector>

#include "common/logging.h"
#include "translator/aggregate_batching_pool.h"
#include "translator/batch.h"
#include "translator/cache.h"
#include "translator/html.h"
#include "translator/logging.h"
#include "translator/parser.h"
#include "translator/response.h"
#include "translator/response_options.h"
#include "translator/threadsafe_batching_pool.h"
#include "translator/translation_model.h"

using marian::bergamot::AggregateBatchingPool;
using marian::bergamot::AnnotatedText;
using marian::bergamot::Batch;
using marian::bergamot::HTML;
using marian::bergamot::Response;
using marian::bergamot::ResponseOptions;
using marian::bergamot::ThreadsafeBatchingPool;
using marian::bergamot::TranslationCache;
using marian::bergamot::TranslationModel;

namespace {

// Made once and kept for the life of the process (never torn down while its threads might still be working).
struct Service {
  explicit Service(size_t workers) : workers(workers), logger(quiet()) {}

  static marian::bergamot::Logger::Config quiet() {
    marian::bergamot::Logger::Config c;
    c.level = "off";
    return c;
  }

  const size_t workers;
  marian::bergamot::Logger logger;
  ThreadsafeBatchingPool<AggregateBatchingPool> pool;
  std::optional<TranslationCache> noCache;  // requests keep a reference to it: it outlives them
  std::atomic<size_t> ids{0};

  // What translations wait on: their texts coming back, or a model they use failing ([failures]: how many times
  // each has, and the latest reason).
  std::mutex lock;
  std::condition_variable changed;
  std::unordered_map<const TranslationModel*, std::pair<uint64_t, std::string>> failures;
};

std::mutex setupLock;
Service* service = nullptr;

void work(size_t slot) {
  Batch batch;
  std::shared_ptr<TranslationModel> m{nullptr};
  while (service->pool.generateBatch(m, batch)) {
    std::string failure;
    try {
      m->translateBatch(slot, batch);
    } catch (const std::exception& e) {
      failure = e.what();
      if (failure.empty()) failure = "an unknown error";
    } catch (...) {
      failure = "an unknown error";
    }
    if (!failure.empty()) {
      std::lock_guard<std::mutex> hold(service->lock);
      auto& f = service->failures[m.get()];
      f.first++;
      f.second = failure;
      service->changed.notify_all();
    }
  }
}

Service* start(size_t workers) {
  std::lock_guard<std::mutex> hold(setupLock);
  if (service == nullptr) {
    // Marian's ABORT throws rather than ending the app, so the reason comes back.
    marian::setThrowExceptionOnAbort(true);
    service = new Service(workers < 1 ? 1 : workers);
    for (size_t i = 0; i < service->workers; i++) std::thread(work, i).detach();
  }
  return service;
}

struct Model {
  std::shared_ptr<TranslationModel> model;
};

void throwIo(JNIEnv* env, const std::string& message) {
  jclass c = env->FindClass("java/io/IOException");
  if (c != nullptr) env->ThrowNew(c, message.c_str());
}

std::string bytes(JNIEnv* env, jbyteArray a) {
  jsize n = env->GetArrayLength(a);
  std::string s(static_cast<size_t>(n), '\0');
  if (n > 0) env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte*>(&s[0]));
  return s;
}

jbyteArray array(JNIEnv* env, const std::string& s) {
  jbyteArray a = env->NewByteArray(static_cast<jsize>(s.size()));
  if (a != nullptr && !s.empty()) env->SetByteArrayRegion(a, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
  return a;
}

std::vector<std::string> split(const std::string& joined) {
  std::vector<std::string> out;
  size_t start = 0;
  while (true) {
    size_t end = joined.find('\0', start);
    if (end == std::string::npos) {
      out.push_back(joined.substr(start));
      return out;
    }
    out.push_back(joined.substr(start, end - start));
    start = end + 1;
  }
}

std::string join(const std::vector<std::string>& texts) {
  std::string out;
  for (size_t i = 0; i < texts.size(); i++) {
    if (i > 0) out.push_back('\0');
    out += texts[i];
  }
  return out;
}

Model* model(jlong handle) { return reinterpret_cast<Model*>(static_cast<intptr_t>(handle)); }

// One pivot's two halves as one response, as Bergamot's services make it (theirs is private to them).
Response combine(Response&& first, Response&& second) {
  Response combined;
  if (!first.alignments.empty()) combined.alignments = marian::bergamot::remapAlignments(first, second);
  combined.source = std::move(first.source);
  combined.target = std::move(second.target);
  combined.qualityScores = std::move(second.qualityScores);
  return combined;
}

// The texts of one call, as they come back from the workers.
struct Job {
  std::vector<Response> responses;
  size_t remaining = 0;
};

// Translates [texts] with [first] (and then [second], pivoting through the language between them), on the workers,
// and waits for all of them, or for either model to fail. [html]: the texts are HTML, whose tags are put back around
// the words they wrapped.
std::vector<std::string> run(const std::shared_ptr<TranslationModel>& first, const std::shared_ptr<TranslationModel>& second,
                             std::vector<std::string>&& texts, bool html) {
  ResponseOptions options;
  options.HTML = html;
  options.alignment = html;
  std::vector<HTML> markup;
  markup.reserve(texts.size());
  // HTML that can't be read is refused here, before anything is queued. HTML leaves the text in its string.
  for (auto& t : texts) markup.emplace_back(std::move(t), html);
  auto job = std::make_shared<Job>();
  job->responses.resize(texts.size());
  job->remaining = texts.size();
  uint64_t firstFailed, secondFailed = 0;
  {
    std::lock_guard<std::mutex> hold(service->lock);
    firstFailed = service->failures[first.get()].first;
    if (second) secondFailed = service->failures[second.get()].first;
  }
  for (size_t i = 0; i < texts.size(); i++) {
    auto done = [job, i](Response&& r) {
      std::lock_guard<std::mutex> hold(service->lock);
      job->responses[i] = std::move(r);
      job->remaining--;
      service->changed.notify_all();
    };
    if (second) {
      // the first half's translation goes on through [second]; the halves are put together when it is back
      auto onward = [second, options, done](Response&& toPivot) {
        auto half = std::make_shared<Response>(std::move(toPivot));
        AnnotatedText intermediate = half->target;
        auto joined = [half, done](Response&& r) { done(combine(std::move(*half), std::move(r))); };
        service->pool.enqueueRequest(second, second->makePivotRequest(service->ids++, std::move(intermediate), joined,
                                                                      options, service->noCache));
      };
      service->pool.enqueueRequest(first, first->makeRequest(service->ids++, std::move(texts[i]), onward, options, service->noCache));
    } else {
      service->pool.enqueueRequest(first, first->makeRequest(service->ids++, std::move(texts[i]), done, options, service->noCache));
    }
  }
  std::vector<Response> responses;
  {
    std::unique_lock<std::mutex> hold(service->lock);
    auto failed = [&]() -> const std::string* {
      auto& f = service->failures[first.get()];
      if (f.first != firstFailed) return &f.second;
      if (second) {
        auto& g = service->failures[second.get()];
        if (g.first != secondFailed) return &g.second;
      }
      return nullptr;
    };
    service->changed.wait(hold, [&] { return job->remaining == 0 || failed() != nullptr; });
    // (what is still queued of these texts is translated all the same, into [job], which it keeps)
    if (job->remaining != 0) throw std::runtime_error(*failed());
    responses = std::move(job->responses);
  }
  std::vector<std::string> out;
  out.reserve(responses.size());
  for (size_t i = 0; i < responses.size(); i++) {
    markup[i].restore(responses[i]);
    out.push_back(std::move(responses[i].target.text));
  }
  return out;
}

}  // namespace

extern "C" {

// Loads a model from [config] (Marian's YAML: the files' paths and how to translate), starting [workers] worker
// threads the first time. It translates a word straight away, so a model that loads but can't translate is refused
// here. A handle to close, or 0 with an IOException.
JNIEXPORT jlong JNICALL Java_com_brainiac_booklark_translate_Bergamot_open(JNIEnv* env, jclass, jbyteArray config, jint workers) {
  try {
    start(static_cast<size_t>(workers < 1 ? 1 : workers));
    auto options = marian::bergamot::parseOptionsFromString(bytes(env, config), /*validate=*/false);
    auto m = std::make_unique<Model>();
    m->model = std::make_shared<TranslationModel>(options, service->workers);
    run(m->model, nullptr, {"Hello."}, false);
    return static_cast<jlong>(reinterpret_cast<intptr_t>(m.release()));
  } catch (const std::exception& e) {
    throwIo(env, std::string("The translation model couldn't be loaded: ") + e.what());
    return 0;
  }
}

// Translates the NUL-separated UTF-8 [texts] with [handle] (or with [handle] and then [then], through the language
// between them, when [then] isn't 0). [html]: the texts are HTML, whose tags stay around the words they wrapped.
JNIEXPORT jbyteArray JNICALL Java_com_brainiac_booklark_translate_Bergamot_translate(JNIEnv* env, jclass, jlong handle,
                                                                                    jlong then, jbyteArray texts,
                                                                                    jboolean html) {
  try {
    if (handle == 0 || service == nullptr) {
      throwIo(env, "No translation model is loaded");
      return nullptr;
    }
    auto first = model(handle)->model;
    std::shared_ptr<TranslationModel> second = then != 0 ? model(then)->model : nullptr;
    std::vector<std::string> sources = split(bytes(env, texts));
    return array(env, join(run(first, second, std::move(sources), html == JNI_TRUE)));
  } catch (const std::exception& e) {
    throwIo(env, std::string("Translating failed: ") + e.what());
    return nullptr;
  }
}

// The model's memory goes once nothing is translating with it.
JNIEXPORT void JNICALL Java_com_brainiac_booklark_translate_Bergamot_close(JNIEnv*, jclass, jlong handle) {
  if (handle != 0) delete model(handle);
}

}  // extern "C"
