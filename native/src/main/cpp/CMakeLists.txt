# The app's own native code: language identification (CLD2) and reading RAR archives (libarchive).
# Both come from git submodules in native/third_party, pinned to a commit.
cmake_minimum_required(VERSION 3.22)
project(bookworm_native C CXX)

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

add_library(bookworm_native SHARED native.cc)
target_include_directories(bookworm_native PRIVATE ${THIRD_PARTY}/libarchive/libarchive)
target_compile_options(bookworm_native PRIVATE -Wall -Werror)
target_link_libraries(bookworm_native PRIVATE cld2 archive_static)
# keep only what is used; 16 KB pages (the default from NDK r28, stated so it stays true)
target_link_options(bookworm_native PRIVATE -Wl,--gc-sections -Wl,-z,max-page-size=16384)
