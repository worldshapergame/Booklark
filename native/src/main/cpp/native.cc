// JNI for the app's native code (see CMakeLists.txt): CLD2's language identification and libarchive's RAR reader.
#include <jni.h>

#include <cerrno>
#include <cstdio>
#include <cstring>
#include <string>

#include "compact_lang_det.h"
#include "encodings.h"

extern "C" {
#include "archive.h"
#include "archive_entry.h"
}

namespace {

void throwIo(JNIEnv* env, const std::string& message) {
  jclass c = env->FindClass("java/io/IOException");
  if (c != nullptr) env->ThrowNew(c, message.c_str());
}

jbyteArray bytes(JNIEnv* env, const std::string& s) {
  jbyteArray out = env->NewByteArray(static_cast<jsize>(s.size()));
  if (out != nullptr) env->SetByteArrayRegion(out, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
  return out;
}

}  // namespace

// The languages of UTF-8 text, likeliest first, as "reliable|code:percent,code:percent" (reliable is 1 or 0;
// percent is the share of the text's letters in that language).
extern "C" JNIEXPORT jstring JNICALL
Java_com_worldshaper_bookworm_nativelib_Cld2_detectUtf8(JNIEnv* env, jclass, jbyteArray utf8) {
  jsize n = env->GetArrayLength(utf8);
  std::string text(static_cast<size_t>(n), '\0');
  env->GetByteArrayRegion(utf8, 0, n, reinterpret_cast<jbyte*>(&text[0]));
  CLD2::CLDHints hints = {nullptr, nullptr, CLD2::UNKNOWN_ENCODING, CLD2::UNKNOWN_LANGUAGE};
  CLD2::Language language3[3];
  int percent3[3];
  double score3[3];
  int textBytes = 0;
  bool reliable = false;
  int valid = 0;
  CLD2::ExtDetectLanguageSummaryCheckUTF8(text.data(), static_cast<int>(text.size()), true, &hints,
                                          CLD2::kCLDFlagBestEffort, language3, percent3, score3, nullptr, &textBytes,
                                          &reliable, &valid);
  std::string out = reliable ? "1|" : "0|";
  bool first = true;
  for (int i = 0; i < 3; i++) {
    if (language3[i] == CLD2::UNKNOWN_LANGUAGE || percent3[i] <= 0) continue;
    if (!first) out += ',';
    first = false;
    out += CLD2::LanguageCode(language3[i]);
    out += ':';
    out += std::to_string(percent3[i]);
  }
  return env->NewStringUTF(out.c_str());
}

// Every regular file in a RAR archive (RAR 1.5 to 4, and RAR 5) written into [dest] as files named 0, 1, 2... in
// the archive's order; directories, links and the like are skipped. Returns the files' names in the archive, as
// UTF-8, each followed by a NUL character. Stops with an IOException when the archive is damaged or encrypted, or when
// the files would take more than [limit] bytes.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_worldshaper_bookworm_nativelib_Rar_extractInto(JNIEnv* env, jclass, jstring jsrc, jstring jdest, jlong limit) {
  const char* src = env->GetStringUTFChars(jsrc, nullptr);
  const char* dest = env->GetStringUTFChars(jdest, nullptr);
  std::string names, error;
  struct archive* a = archive_read_new();
  archive_read_support_format_rar(a);
  archive_read_support_format_rar5(a);
  if (archive_read_open_filename(a, src, 1 << 16) != ARCHIVE_OK) {
    error = std::string("can't open the archive: ") + (archive_error_string(a) ? archive_error_string(a) : "unknown");
  } else {
    struct archive_entry* entry;
    long long total = 0;
    int index = 0;
    std::string buffer(1 << 16, '\0');
    for (;;) {
      int r = archive_read_next_header(a, &entry);
      if (r == ARCHIVE_EOF) break;
      if (r < ARCHIVE_WARN) {
        error = std::string("damaged archive: ") + (archive_error_string(a) ? archive_error_string(a) : "unknown");
        break;
      }
      if (archive_entry_filetype(entry) != AE_IFREG) continue;
      if (archive_entry_is_encrypted(entry)) {
        error = "the archive is encrypted";
        break;
      }
      const char* name = archive_entry_pathname_utf8(entry);
      if (name == nullptr) name = archive_entry_pathname(entry);
      std::string path = std::string(dest) + "/" + std::to_string(index);
      FILE* f = fopen(path.c_str(), "wb");
      if (f == nullptr) {
        error = std::string("can't write ") + path + ": " + strerror(errno);
        break;
      }
      for (;;) {
        la_ssize_t got = archive_read_data(a, &buffer[0], buffer.size());
        if (got == 0) break;
        if (got < 0) {
          error = std::string("damaged archive: ") + (archive_error_string(a) ? archive_error_string(a) : "unknown");
          break;
        }
        total += got;
        if (total > limit) {
          error = "the archive is too big to unpack here";
          break;
        }
        if (fwrite(buffer.data(), 1, static_cast<size_t>(got), f) != static_cast<size_t>(got)) {
          error = std::string("can't write ") + path + ": " + strerror(errno);
          break;
        }
      }
      if (fclose(f) != 0 && error.empty()) error = std::string("can't write ") + path + ": " + strerror(errno);
      if (!error.empty()) break;
      names += name != nullptr ? name : "";
      names += '\0';
      index++;
    }
  }
  archive_read_free(a);
  env->ReleaseStringUTFChars(jsrc, src);
  env->ReleaseStringUTFChars(jdest, dest);
  if (!error.empty()) {
    throwIo(env, error);
    return nullptr;
  }
  return bytes(env, names);
}
