# Translation on the phone: Bergamot, the translator Firefox uses (MPL-2.0), with its fork of Marian (MIT), from
# Mozilla's own repository (third_party/translations, only its inference/ folder and the submodules that needs:
# sentencepiece, intgemm on x86, ruy and simd_utils on ARM, ssplit-cpp), and PCRE2 (BSD-3-Clause) for ssplit's
# sentence splitting. Built into its own library, booklark_translate, so reading never loads it.
#
# Built two ways: by the app's CMakeLists.txt for Android, and on its own (cmake -S this folder) for this machine, so
# the JVM tests of :translate can translate with real models.
cmake_minimum_required(VERSION 3.22)
if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
  project(booklark_translate C CXX)
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()
get_filename_component(TRANSLATE_THIRD_PARTY ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party ABSOLUTE)
# some of the third-party folders still ask for CMake 2.x/3.0 behaviour, which CMake 4 no longer offers
set(CMAKE_POLICY_VERSION_MINIMUM 3.5)
set(INFERENCE ${TRANSLATE_THIRD_PARTY}/translations/inference)

# PCRE2: the 8-bit library only, static, without its JIT (which needs another submodule, sljit) or any tools
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_STATIC_LIBS ON CACHE BOOL "" FORCE)
foreach(opt PCRE2_BUILD_PCRE2_16 PCRE2_BUILD_PCRE2_32 PCRE2_SUPPORT_JIT PCRE2_BUILD_PCRE2GREP PCRE2_BUILD_TESTS
            PCRE2_SUPPORT_LIBBZ2 PCRE2_SUPPORT_LIBZ PCRE2_SUPPORT_LIBEDIT PCRE2_SUPPORT_LIBREADLINE PCRE2_SHOW_REPORT
            PCRE2_SYMVERS)
  set(${opt} OFF CACHE BOOL "" FORCE)
endforeach()
set(PCRE2_BUILD_PCRE2_8 ON CACHE BOOL "" FORCE)
set(PCRE2_STATIC_PIC ON CACHE BOOL "" FORCE)
add_subdirectory(${TRANSLATE_THIRD_PARTY}/pcre2 pcre2 EXCLUDE_FROM_ALL)

# ssplit-cpp's two sources, linked to that PCRE2 (its own CMake looks for one on the system, or downloads one)
set(SSPLIT ${INFERENCE}/3rd_party/ssplit-cpp/src/ssplit)
add_library(ssplit STATIC ${SSPLIT}/ssplit.cpp ${SSPLIT}/regex.cpp)
target_include_directories(ssplit PUBLIC ${SSPLIT})
target_compile_definitions(ssplit PUBLIC PCRE2_STATIC)
target_link_libraries(ssplit PUBLIC pcre2-8-static)
target_compile_options(ssplit PRIVATE -w)

# Marian, CPU only: no CUDA, MKL, FBGEMM, NCCL, MPI or programs; threads on (the phone translates on several cores).
# On ARM it multiplies with ruy and simd_utils by itself; on x86 its 8-bit products are intgemm's, and its float ones
# (attention) would need a BLAS library, so they are ruy's there too (USE_RUY brings ruy in, USE_RUY_SGEMM uses it).
# Its CMake sets its own compiler flags (-march=BUILD_ARCH among them) for its folder only.
foreach(opt COMPILE_CUDA USE_MKL USE_FBGEMM USE_NCCL USE_MPI USE_DOXYGEN USE_CCACHE USE_CUDNN COMPILE_SERVER
            COMPILE_EXAMPLES COMPILE_TESTS COMPILE_WASM USE_WASM_COMPATIBLE_SOURCE GENERATE_MARIAN_INSTALL_TARGETS
            USE_APPLE_ACCELERATE)
  set(${opt} OFF CACHE BOOL "" FORCE)
endforeach()
foreach(opt COMPILE_CPU USE_SENTENCEPIECE USE_STATIC_LIBS COMPILE_LIBRARY_ONLY USE_THREADS USE_RUY USE_RUY_SGEMM)
  set(${opt} ON CACHE BOOL "" FORCE)
endforeach()
# The CPU it is compiled for, never this machine's own (Marian would look at it only for "native"): the host build is
# cached and run on other machines too. Android's x86_64 promises SSE4.2 (x86-64-v2); intgemm picks AVX2 or AVX-512
# by itself when the CPU has them.
if(NOT BUILD_ARCH)
  if(ANDROID_ABI STREQUAL "arm64-v8a" OR (NOT ANDROID AND CMAKE_SYSTEM_PROCESSOR MATCHES "^(aarch64|arm64|ARM64)$"))
    set(BUILD_ARCH armv8-a CACHE STRING "" FORCE)
  elseif(ANDROID_ABI STREQUAL "x86_64" OR (NOT ANDROID AND CMAKE_SYSTEM_PROCESSOR MATCHES "^(x86_64|AMD64|amd64)$"))
    set(BUILD_ARCH x86-64-v2 CACHE STRING "" FORCE)
  else()
    set(BUILD_ARCH native CACHE STRING "" FORCE)
  endif()
endif()
# sentencepiece's own options: a static library, no protobuf from the system, no programs
set(SPM_ENABLE_SHARED OFF CACHE BOOL "" FORCE)
set(SPM_ENABLE_TCMALLOC OFF CACHE BOOL "" FORCE)
# Marian writes common/git_revision.h with `git log`, redone whenever .git/logs/HEAD changes, and works out that
# path as if Marian were a repository's top folder or its direct submodule. Here it is neither, so that path is
# wrong and the build stops. The header (ignored by the submodule's .gitignore) is written here instead, and
# Marian's rule for it left out.
set(MARIAN_REVISION_H ${INFERENCE}/marian-fork/src/common/git_revision.h)
set(MARIAN_REVISION "#define GIT_REVISION \"mozilla/translations, built for Booklark\"\n")
if(EXISTS ${MARIAN_REVISION_H})
  file(READ ${MARIAN_REVISION_H} MARIAN_REVISION_NOW)
endif()
if(NOT MARIAN_REVISION_NOW STREQUAL MARIAN_REVISION)
  file(WRITE ${MARIAN_REVISION_H} "${MARIAN_REVISION}")
endif()
function(add_custom_command)
  if(ARGV0 STREQUAL "OUTPUT" AND ARGV1 STREQUAL MARIAN_REVISION_H)
    return()
  endif()
  _add_custom_command(${ARGV})
endfunction()
# Marian replaces the compiler flags for its folder (SentencePiece, intgemm, ruy and the rest with it), the NDK's own
# among them; those are put back as options, which its folder inherits all the same: unused code left out, and the
# stack and buffer checks every other library of the app has.
if(ANDROID)
  add_compile_options(-ffunction-sections -fdata-sections -funwind-tables -fstack-protector-strong)
  add_compile_definitions(_FORTIFY_SOURCE=2)
endif()
add_subdirectory(${INFERENCE}/marian-fork marian EXCLUDE_FROM_ALL)
# newer compilers warn where it was written for older ones; its -Werror is its own CI's business
foreach(t marian sentencepiece-static sentencepiece_train-static)
  if(TARGET ${t})
    target_compile_options(${t} PRIVATE -Wno-error)
  endif()
endforeach()
# One line of SentencePiece's trainer (Marian links it; the app never trains) gives an enum with no fixed type the
# value -1 in a constexpr, which clang 21 (NDK r29) refuses outright. That file is compiled from a copy with the one
# word changed; a newer SentencePiece without the line stops the build here, so the copy can go.
set(SPM_SRC ${INFERENCE}/marian-fork/src/3rd_party/sentencepiece/src)
file(READ ${SPM_SRC}/trainer_interface.cc SPM_TRAINER)
string(REPLACE "constexpr unicode_script::ScriptType kAnyType" "const unicode_script::ScriptType kAnyType"
    SPM_TRAINER_FIXED "${SPM_TRAINER}")
if(SPM_TRAINER_FIXED STREQUAL SPM_TRAINER)
  message(FATAL_ERROR "SentencePiece's trainer_interface.cc no longer has the line fixed here: drop the fix")
endif()
set(SPM_TRAINER_COPY ${CMAKE_CURRENT_BINARY_DIR}/sentencepiece-fixed/trainer_interface.cc)
if(EXISTS ${SPM_TRAINER_COPY})
  file(READ ${SPM_TRAINER_COPY} SPM_TRAINER_NOW)
endif()
if(NOT SPM_TRAINER_NOW STREQUAL SPM_TRAINER_FIXED)
  file(WRITE ${SPM_TRAINER_COPY} "${SPM_TRAINER_FIXED}")
endif()
get_target_property(SPM_TRAIN_SOURCES sentencepiece_train-static SOURCES)
list(FIND SPM_TRAIN_SOURCES trainer_interface.cc SPM_TRAINER_AT)
if(SPM_TRAINER_AT LESS 0)
  message(FATAL_ERROR "sentencepiece_train-static no longer lists trainer_interface.cc")
endif()
list(REMOVE_AT SPM_TRAIN_SOURCES ${SPM_TRAINER_AT})
list(APPEND SPM_TRAIN_SOURCES ${SPM_TRAINER_COPY})
set_target_properties(sentencepiece_train-static PROPERTIES SOURCES "${SPM_TRAIN_SOURCES}")
target_include_directories(sentencepiece_train-static PRIVATE ${SPM_SRC})
# Marian, making its loggers, takes the process's SIGSEGV and SIGFPE (and std::terminate) for itself, to end with its
# own message. In an app the runtime handles those first (Android chains them); a desktop JVM, which uses SIGSEGV for
# its own null checks and safepoints, has them taken away, and its next one ends the process. So logging.cpp is
# compiled from a copy that leaves the handlers alone; a Marian that no longer sets them stops the build here.
set(MARIAN_LOGGING ${INFERENCE}/marian-fork/src/common/logging.cpp)
file(READ ${MARIAN_LOGGING} MARIAN_LOGGING_SRC)
string(REPLACE "\n  setErrorHandlers();\n  return loggers;" "\n  return loggers;" MARIAN_LOGGING_FIXED "${MARIAN_LOGGING_SRC}")
string(REPLACE "#include \"logging.h\"" "#include \"common/logging.h\"" MARIAN_LOGGING_FIXED "${MARIAN_LOGGING_FIXED}")
string(REPLACE "static void setErrorHandlers();" "[[maybe_unused]] static void setErrorHandlers();" MARIAN_LOGGING_FIXED "${MARIAN_LOGGING_FIXED}")
if(NOT MARIAN_LOGGING_SRC MATCHES "\n  setErrorHandlers\\(\\);\n  return loggers;" OR NOT MARIAN_LOGGING_FIXED MATCHES "common/logging.h")
  message(FATAL_ERROR "Marian's logging.cpp no longer sets its handlers as fixed here: look again")
endif()
set(MARIAN_LOGGING_COPY ${CMAKE_CURRENT_BINARY_DIR}/marian-fixed/logging.cpp)
if(EXISTS ${MARIAN_LOGGING_COPY})
  file(READ ${MARIAN_LOGGING_COPY} MARIAN_LOGGING_NOW)
endif()
if(NOT MARIAN_LOGGING_NOW STREQUAL MARIAN_LOGGING_FIXED)
  file(WRITE ${MARIAN_LOGGING_COPY} "${MARIAN_LOGGING_FIXED}")
endif()
get_target_property(MARIAN_SOURCES marian SOURCES)
list(FIND MARIAN_SOURCES common/logging.cpp MARIAN_LOGGING_AT)
if(MARIAN_LOGGING_AT LESS 0)
  message(FATAL_ERROR "Marian no longer lists common/logging.cpp")
endif()
list(REMOVE_AT MARIAN_SOURCES ${MARIAN_LOGGING_AT})
list(APPEND MARIAN_SOURCES ${MARIAN_LOGGING_COPY})
set_target_properties(marian PROPERTIES SOURCES "${MARIAN_SOURCES}")
# Pathie (Marian's file paths) calls iconv to convert file names and has a glob function; Android's C library has
# both from API 28 only, and the app runs from 26. Android's file names are UTF-8, which pathie is told, so it never
# converts, and Marian never globs: both are linked weakly (null below API 28) and never called.
if(ANDROID)
  target_compile_definitions(pathie-cpp PRIVATE PATHIE_ASSUME_UTF8_ON_UNIX __ANDROID_UNAVAILABLE_SYMBOLS_ARE_WEAK__)
  target_compile_options(pathie-cpp PRIVATE -Wno-unguarded-availability -Wno-unguarded-availability-new)
endif()
# Faiss (in Marian, for its LSH shortlists) uses SSE's types and functions on x86 without including their headers,
# which glibc's headers happen to bring in and Android's don't.
if(CMAKE_SYSTEM_PROCESSOR MATCHES "^(x86_64|AMD64|amd64|i.86)$")
  target_compile_options(faiss PRIVATE "SHELL:-include immintrin.h")
endif()

# Bergamot's translator: its sources as its CMake lists them
set(BERGAMOT ${INFERENCE}/src/translator)
file(STRINGS ${INFERENCE}/BERGAMOT_VERSION BERGAMOT_VERSION LIMIT_COUNT 1)
set(BERGAMOT_GENERATED ${CMAKE_CURRENT_BINARY_DIR}/bergamot-generated/translator)
file(WRITE ${BERGAMOT_GENERATED}/project_version.h
    "#pragma once\n#include <string>\nnamespace marian {\nnamespace bergamot {\n"
    "inline std::string bergamotBuildVersion() { return \"${BERGAMOT_VERSION}\"; }\n}\n}\n")
add_library(bergamot STATIC
    ${BERGAMOT}/byte_array_util.cpp ${BERGAMOT}/text_processor.cpp ${BERGAMOT}/translation_model.cpp
    ${BERGAMOT}/request.cpp ${BERGAMOT}/batching_pool.cpp ${BERGAMOT}/aggregate_batching_pool.cpp
    ${BERGAMOT}/response_builder.cpp ${BERGAMOT}/quality_estimator.cpp ${BERGAMOT}/batch.cpp
    ${BERGAMOT}/annotation.cpp ${BERGAMOT}/service.cpp ${BERGAMOT}/parser.cpp ${BERGAMOT}/response.cpp
    ${BERGAMOT}/html.cpp ${BERGAMOT}/xh_scanner.cpp)
get_property(MARIAN_INCLUDES DIRECTORY ${INFERENCE}/marian-fork/src PROPERTY INCLUDE_DIRECTORIES)
target_include_directories(bergamot PUBLIC ${INFERENCE} ${INFERENCE}/src ${MARIAN_INCLUDES}
    ${INFERENCE}/marian-fork/src ${CMAKE_CURRENT_BINARY_DIR}/bergamot-generated)
target_link_libraries(bergamot PUBLIC marian ssplit)
target_compile_options(bergamot PRIVATE -w)
# Marian's headers depend on the definitions Marian is compiled with (ARM, FMA and SSE choose simd_utils on ARM;
# COMPILE_CPU, USE_PTHREADS and the rest), which it sets for its own folder only. Bergamot's sources and ours include
# those headers, so they get the same definitions, and the flags that go with them (the CPU, lax vector conversions).
get_property(MARIAN_DEFINITIONS DIRECTORY ${INFERENCE}/marian-fork/src PROPERTY COMPILE_DEFINITIONS)
get_directory_property(MARIAN_CXX_FLAGS DIRECTORY ${INFERENCE}/marian-fork/src DEFINITION CMAKE_CXX_FLAGS)
separate_arguments(MARIAN_CXX_FLAGS UNIX_COMMAND "${MARIAN_CXX_FLAGS}")
list(FILTER MARIAN_CXX_FLAGS INCLUDE REGEX "^(-D.+|-march=.+|-m[a-z0-9.-]+|-flax-vector-conversions|-fno-strict-aliasing)$")
if(NOT "COMPILE_CPU=1" IN_LIST MARIAN_DEFINITIONS)
  message(FATAL_ERROR "Marian's compile definitions weren't found: ${MARIAN_DEFINITIONS}")
endif()
target_compile_definitions(bergamot PUBLIC ${MARIAN_DEFINITIONS})
target_compile_options(bergamot PUBLIC ${MARIAN_CXX_FLAGS} -flax-vector-conversions)
message(STATUS "Bergamot and Booklark's translator compile with Marian's ${MARIAN_DEFINITIONS} ${MARIAN_CXX_FLAGS}")

# The JNI library: com.brainiac.booklark.translate.Bergamot
add_library(booklark_translate SHARED ${CMAKE_CURRENT_LIST_DIR}/translate.cc)
target_link_libraries(booklark_translate PRIVATE bergamot)
# only the JNI functions (JNIEXPORT) are visible outside the library
target_compile_options(booklark_translate PRIVATE -fvisibility=hidden -fvisibility-inlines-hidden)
if(ANDROID)
  target_link_libraries(booklark_translate PRIVATE log)
  # keep only what is used: only the JNI functions are exported, the static libraries' symbols stay inside, so
  # whatever they hold that the translator doesn't reach is left out; 16 KB pages (the default from NDK r28, stated
  # so it stays true)
  target_link_options(booklark_translate PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
else()
  find_package(JNI REQUIRED)
  target_include_directories(booklark_translate PRIVATE ${JNI_INCLUDE_DIRS})
endif()
