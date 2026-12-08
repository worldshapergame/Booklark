# Making pictures larger: ncnn (BSD-3-Clause, Tencent; third_party/ncnn and its glslang, for the GPU's shaders) running
# Real-ESRGAN's compact models. Built into its own library, booklark_upscale, so reading never loads it.
#
# Built two ways: by the app's CMakeLists.txt for Android, and on its own (cmake -S this folder) for this machine, so
# the JVM tests of :vision can enhance pictures with the same code.
cmake_minimum_required(VERSION 3.22)
if(CMAKE_SOURCE_DIR STREQUAL CMAKE_CURRENT_SOURCE_DIR)
  project(booklark_upscale C CXX)
endif()

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()
get_filename_component(UPSCALE_THIRD_PARTY ${CMAKE_CURRENT_LIST_DIR}/../../../../third_party ABSOLUTE)
# glslang still asks for older CMake behaviour in places, which CMake 4 no longer offers
set(CMAKE_POLICY_VERSION_MINIMUM 3.5)

# ncnn, static, with Vulkan through its own small loader (no Vulkan SDK at build time; the phone's driver is opened
# when the app runs, and without one the CPU does the work). Only inference: no tools, examples, benchmark, Python,
# C API or install; no int8 or bf16 models; none of its picture helpers (the Kotlin side converts pixels).
foreach(opt NCNN_BUILD_TOOLS NCNN_BUILD_EXAMPLES NCNN_BUILD_BENCHMARK NCNN_BUILD_TESTS NCNN_PYTHON NCNN_C_API
            NCNN_INSTALL_SDK NCNN_SHARED_LIB NCNN_INT8 NCNN_BF16 NCNN_PIXEL NCNN_PIXEL_ROTATE NCNN_PIXEL_AFFINE
            NCNN_PIXEL_DRAWING NCNN_SYSTEM_GLSLANG NCNN_BENCHMARK)
  set(${opt} OFF CACHE BOOL "" FORCE)
endforeach()
foreach(opt NCNN_VULKAN NCNN_SIMPLEVK NCNN_STRING NCNN_THREADS NCNN_OPENMP)
  set(${opt} ON CACHE BOOL "" FORCE)
endforeach()
# Only the layers Real-ESRGAN's compact models are made of, and those ncnn makes inside them (padding, packing and
# casting between precisions, reshaping on the GPU): the rest of ncnn's hundred-odd layers, and their GPU shaders,
# stay out of the library.
set(UPSCALE_LAYERS Input Split Convolution PReLU PixelShuffle Interp BinaryOp Padding Crop Packing Flatten Cast Reshape Bias Scale)
file(STRINGS ${UPSCALE_THIRD_PARTY}/ncnn/src/CMakeLists.txt ncnn_layers REGEX "^ncnn_add_layer\\(")
foreach(line ${ncnn_layers})
  string(REGEX REPLACE "^ncnn_add_layer\\(([A-Za-z0-9_]+).*" "\\1" layer "${line}")
  string(TOLOWER ${layer} lower)
  if(layer IN_LIST UPSCALE_LAYERS)
    set(WITH_LAYER_${lower} ON CACHE BOOL "" FORCE)
  else()
    set(WITH_LAYER_${lower} OFF CACHE BOOL "" FORCE)
  endif()
endforeach()
add_subdirectory(${UPSCALE_THIRD_PARTY}/ncnn ncnn EXCLUDE_FROM_ALL)

add_library(booklark_upscale SHARED ${CMAKE_CURRENT_LIST_DIR}/upscale.cc)
target_link_libraries(booklark_upscale PRIVATE ncnn)
target_compile_options(booklark_upscale PRIVATE -Wall -Werror -fvisibility=hidden -fvisibility-inlines-hidden)
if(ANDROID)
  # only the JNI functions are exported, the static libraries' symbols stay inside, so whatever ncnn holds that the
  # upscaler doesn't reach is left out; 16 KB pages (the default from NDK r28, stated so it stays true)
  target_link_options(booklark_upscale PRIVATE -Wl,--gc-sections -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
else()
  find_package(JNI REQUIRED)
  target_include_directories(booklark_upscale PRIVATE ${JNI_INCLUDE_DIRS})
  target_link_options(booklark_upscale PRIVATE -Wl,--exclude-libs,ALL)
endif()
