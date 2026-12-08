# The app's own native code: language identification (CLD2), reading RAR archives (libarchive) and the phonemes Piper's
# voices speak from (espeak-ng), in booklark_native; translation (Bergamot), in booklark_translate (see translate/);
# making pictures larger (ncnn), in booklark_upscale (see upscale/).
# Each comes from a git submodule in native/third_party, pinned to a commit.
cmake_minimum_required(VERSION 3.22)
project(booklark_native C CXX)

set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(THIRD_PARTY ${CMAKE_CURRENT_SOURCE_DIR}/../../../third_party)

# CLD2 (Apache-2.0) with its smaller "chrome" tables: 83 languages
set(CLD2 ${THIRD_PARTY}/cld2/internal)
add_library(cld2 STATIC
    ${CLD2}/cldutil.cc ${CLD2}/cldutil_shared.cc ${CLD2}/compact_lang_det.cc ${CLD2}/compact_lang_det_hint_code.cc
    ${CLD2}/compact_lang_det_impl.cc ${CLD2}/debug.cc ${CLD2}/fixunicodevalue.cc ${CLD2}/generated_entities.cc
    ${CLD2}/generated_language.cc ${CLD2}/generated_ulscript.cc ${CLD2}/getonescriptspan.cc ${CLD2}/lang_script.cc
    ${CLD2}/offsetmap.cc ${CLD2}/scoreonescriptspan.cc ${CLD2}/tote.cc ${CLD2}/utf8statetable.cc
    ${CLD2}/cld_generated_cjk_uni_prop_80.cc ${CLD2}/cld2_generated_cjk_compatible.cc
    ${CLD2}/cld_generated_cjk_delta_bi_4.cc ${CLD2}/generated_distinct_bi_0.cc
    ${CLD2}/cld2_generated_quadchrome_2.cc ${CLD2}/cld2_generated_deltaoctachrome.cc
    ${CLD2}/cld2_generated_distinctoctachrome.cc ${CLD2}/cld_generated_score_quad_octa_2.cc)
target_include_directories(cld2 PUBLIC ${CLD2} ${THIRD_PARTY}/cld2/public)
# old code: its tables narrow ints to chars, which clang treats as an error in C++11 and later
target_compile_options(cld2 PRIVATE -w -Wno-c++11-narrowing -ffunction-sections -fdata-sections)

# libarchive (BSD-2): built without any optional library; only its RAR readers end up in the app. Its warnings are
# its own business: it makes them errors in debug builds, and some of its code is unused without the optional libraries
foreach(opt WERROR MBEDTLS NETTLE OPENSSL LIBB2 LZ4 LZO LZMA ZSTD ZLIB BZip2 LIBXML2 EXPAT WIN32_XMLLITE PCREPOSIX PCRE2POSIX
            LIBGCC CNG TAR TAR_SHARED CPIO CPIO_SHARED CAT CAT_SHARED UNZIP UNZIP_SHARED XATTR ACL ICONV TEST COVERAGE
            INSTALL CLANG_TIDY)
  set(ENABLE_${opt} OFF CACHE BOOL "" FORCE)
endforeach()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
add_subdirectory(${THIRD_PARTY}/libarchive libarchive EXCLUDE_FROM_ALL)
target_compile_options(archive_static PRIVATE -ffunction-sections -fdata-sections)

# espeak-ng (GPL-3.0-or-later), at the commit Piper 1.9 builds with, so its phonemes are the ones Piper's voices were
# trained on. Only text to phonemes is used: no audio, MBROLA, sonic, Klatt or speech-player, and no thread of its own.
# Its sources are listed here rather than through its CMake, which fetches sonic from the network when configured.
set(ESPEAK ${THIRD_PARTY}/espeak-ng/src)
set(ESPEAK_CONFIG ${CMAKE_CURRENT_BINARY_DIR}/espeak-config)
file(WRITE ${ESPEAK_CONFIG}/config.h [=[
#define HAVE_MKSTEMP 1
#define HAVE_NBTOOL_CONFIG_H 0
#define HAVE_DECL_OPTRESET 0
#define HAVE_SYS_ENDIAN_H 0
#define HAVE_ISWBLANK 1
#define USE_ASYNC 0
#define USE_KLATT 0
#define USE_LIBPCAUDIO 0
#define USE_LIBSONIC 0
#define USE_MBROLA 0
#define USE_SPEECHPLAYER 0
#define PACKAGE_VERSION "1.52.0.1"
]=])
add_library(ucd STATIC
    ${ESPEAK}/ucd-tools/src/case.c ${ESPEAK}/ucd-tools/src/categories.c ${ESPEAK}/ucd-tools/src/ctype.c
    ${ESPEAK}/ucd-tools/src/proplist.c ${ESPEAK}/ucd-tools/src/scripts.c ${ESPEAK}/ucd-tools/src/tostring.c)
target_include_directories(ucd PUBLIC ${ESPEAK}/ucd-tools/src/include)
target_compile_options(ucd PRIVATE -ffunction-sections -fdata-sections)
set(ESPEAK_LIB ${ESPEAK}/libespeak-ng)
add_library(espeak STATIC
    ${ESPEAK_LIB}/common.c ${ESPEAK_LIB}/mnemonics.c ${ESPEAK_LIB}/error.c ${ESPEAK_LIB}/ieee80.c
    ${ESPEAK_LIB}/compiledata.c ${ESPEAK_LIB}/compiledict.c ${ESPEAK_LIB}/dictionary.c ${ESPEAK_LIB}/encoding.c
    ${ESPEAK_LIB}/intonation.c ${ESPEAK_LIB}/langopts.c ${ESPEAK_LIB}/numbers.c ${ESPEAK_LIB}/phoneme.c
    ${ESPEAK_LIB}/phonemelist.c ${ESPEAK_LIB}/readclause.c ${ESPEAK_LIB}/setlengths.c ${ESPEAK_LIB}/soundicon.c
    ${ESPEAK_LIB}/spect.c ${ESPEAK_LIB}/ssml.c ${ESPEAK_LIB}/synthdata.c ${ESPEAK_LIB}/synthesize.c
    ${ESPEAK_LIB}/tr_languages.c ${ESPEAK_LIB}/translate.c ${ESPEAK_LIB}/translateword.c ${ESPEAK_LIB}/voices.c
    ${ESPEAK_LIB}/wavegen.c ${ESPEAK_LIB}/speech.c ${ESPEAK_LIB}/espeak_api.c)
target_include_directories(espeak BEFORE PRIVATE ${ESPEAK}/include/compat ${ESPEAK_CONFIG})
target_include_directories(espeak PUBLIC ${ESPEAK}/include)
# N_PATH_HOME: room for the data folder's path (160 bytes otherwise; a longer one would be cut short). Its own warnings
# are its own business.
target_compile_definitions(espeak PRIVATE LIBESPEAK_NG_EXPORT=1 N_PATH_HOME=4096 PATH_ESPEAK_DATA="/nonexistent")
target_compile_options(espeak PRIVATE -w -fvisibility=hidden -fno-exceptions -fwrapv -ffunction-sections -fdata-sections)
target_link_libraries(espeak PRIVATE ucd)

add_library(booklark_native SHARED native.cc espeak.cc)
target_include_directories(booklark_native PRIVATE ${THIRD_PARTY}/libarchive/libarchive)
target_compile_options(booklark_native PRIVATE -Wall -Werror)
target_link_libraries(booklark_native PRIVATE cld2 archive_static espeak ucd)
# keep only what is used; 16 KB pages (the default from NDK r28, stated so it stays true)
target_link_options(booklark_native PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)

# translation, in a library of its own, loaded only when something is translated
add_subdirectory(translate)

# making pictures larger, in a library of its own, loaded only when pictures are enhanced
add_subdirectory(upscale)
