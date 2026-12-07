// JNI for espeak-ng's text-to-phonemes, the way Piper's own bridge (piper1-gpl, espeakbridge.c) calls it: one clause at
// a time, in IPA, each with the punctuation that ended it and whether that ends a sentence. Piper's voices were
// trained on exactly this, so the phonemes must come out the same way.
#include <jni.h>

#include <cstring>
#include <string>
#include <vector>

#include <espeak-ng/speak_lib.h>

namespace {

// espeak-ng's clause types, as Piper reads them
constexpr int kIntonationFullStop = 0x00000000;
constexpr int kIntonationComma = 0x00001000;
constexpr int kIntonationQuestion = 0x00002000;
constexpr int kIntonationExclamation = 0x00003000;
constexpr int kTypeClause = 0x00040000;
constexpr int kTypeSentence = 0x00080000;
constexpr int kPeriod = 40 | kIntonationFullStop | kTypeSentence;
constexpr int kComma = 20 | kIntonationComma | kTypeClause;
constexpr int kQuestion = 40 | kIntonationQuestion | kTypeSentence;
constexpr int kExclamation = 45 | kIntonationExclamation | kTypeSentence;
constexpr int kColon = 30 | kIntonationFullStop | kTypeClause;
constexpr int kSemicolon = 30 | kIntonationComma | kTypeClause;

// The data folder espeak-ng was started with: it may only be started once for a folder (starting it again frees the
// tables the current voice points into). Callers take turns (Espeak.kt is synchronized).
std::string started;

void throwNew(JNIEnv* env, const char* type, const std::string& message) {
  jclass c = env->FindClass(type);
  if (c != nullptr) env->ThrowNew(c, message.c_str());
}

jbyteArray bytes(JNIEnv* env, const char* p, size_t n) {
  jbyteArray out = env->NewByteArray(static_cast<jsize>(n));
  if (out != nullptr) env->SetByteArrayRegion(out, 0, static_cast<jsize>(n), reinterpret_cast<const jbyte*>(p));
  return out;
}

std::string utf8(JNIEnv* env, jbyteArray a) {
  jsize n = env->GetArrayLength(a);
  std::string s(static_cast<size_t>(n), '\0');
  env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte*>(&s[0]));
  return s;
}

}  // namespace

// The clauses of UTF-8 [text] in espeak-ng voice [voice], with the data in folder [dir]: two arrays for each clause,
// its phonemes (UTF-8 IPA) and two bytes, the punctuation that ended it (0 for none) and 1 when it ends a sentence.
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_brainiac_booklark_nativelib_Espeak_clausesUtf8(JNIEnv* env, jclass, jbyteArray dirUtf8, jbyteArray voiceUtf8,
                                                       jbyteArray textUtf8) {
  std::string dir = utf8(env, dirUtf8);
  if (started != dir) {
    if (!started.empty()) {
      espeak_Terminate();
      started.clear();
    }
    if (espeak_Initialize(AUDIO_OUTPUT_SYNCHRONOUS, 0, dir.c_str(), espeakINITIALIZE_DONT_EXIT) < 0) {
      throwNew(env, "java/io/IOException", "espeak-ng couldn't start with the data in " + dir);
      return nullptr;
    }
    started = dir;
  }
  std::string voice = utf8(env, voiceUtf8);
  if (espeak_SetVoiceByName(voice.c_str()) != EE_OK) {
    throwNew(env, "java/lang/IllegalArgumentException", "espeak-ng has no voice " + voice);
    return nullptr;
  }

  std::string text = utf8(env, textUtf8);
  std::vector<std::string> parts;  // for each clause: its phonemes, then its ending
  const void* p = text.c_str();
  while (p != nullptr) {
    int terminator = 0;
    const char* phonemes = espeak_TextToPhonemesWithTerminator(&p, espeakCHARS_AUTO, espeakPHONEMES_IPA, &terminator);
    terminator &= 0x000FFFFF;
    char end = 0;
    if (terminator == kPeriod) end = '.';
    else if (terminator == kQuestion) end = '?';
    else if (terminator == kExclamation) end = '!';
    else if (terminator == kComma) end = ',';
    else if (terminator == kColon) end = ':';
    else if (terminator == kSemicolon) end = ';';
    parts.emplace_back(phonemes != nullptr ? phonemes : "");
    parts.push_back(std::string{end, static_cast<char>((terminator & kTypeSentence) == kTypeSentence ? 1 : 0)});
  }
  jclass byteArray = env->FindClass("[B");
  if (byteArray == nullptr) return nullptr;
  jobjectArray result = env->NewObjectArray(static_cast<jsize>(parts.size()), byteArray, nullptr);
  if (result == nullptr) return nullptr;
  for (size_t i = 0; i < parts.size(); i++) {
    jbyteArray a = bytes(env, parts[i].data(), parts[i].size());
    if (a == nullptr) return nullptr;
    env->SetObjectArrayElement(result, static_cast<jsize>(i), a);
    env->DeleteLocalRef(a);
  }
  return result;
}
