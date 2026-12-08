# ONNX Runtime's JNI library (the native half of its Java API), built from the same source as Booklark's
# libonnxruntime.so and linked against it. The Maven package's own is linked against Microsoft's full build and needs
# its NNAPI provider, which ours leaves out, so with it the phone can't load ONNX Runtime at all.
#
# Configured by build.sh: ORT_SOURCE (the ONNX Runtime checkout), ORT_BUILD (its build folder, which has
# onnxruntime_config.h), ORT_LIBRARY (the libonnxruntime.so built there) and JNI_HEADERS (javac -h of the same
# checkout's Java classes, which the Maven package's classes are built from).
cmake_minimum_required(VERSION 3.22)
project(onnxruntime4j_jni C)

file(GLOB sources CONFIGURE_DEPENDS "${ORT_SOURCE}/java/src/main/native/*.c")
add_library(onnxruntime4j_jni SHARED ${sources})
set_target_properties(onnxruntime4j_jni PROPERTIES C_STANDARD 11)
target_include_directories(onnxruntime4j_jni PRIVATE
  "${ORT_SOURCE}/include"
  "${ORT_SOURCE}/include/onnxruntime/core/session"
  "${ORT_SOURCE}/orttraining/orttraining/training_api/include"
  "${ORT_BUILD}"
  "${JNI_HEADERS}")

add_library(onnxruntime SHARED IMPORTED)
set_target_properties(onnxruntime PROPERTIES IMPORTED_LOCATION "${ORT_LIBRARY}")
target_link_libraries(onnxruntime4j_jni PRIVATE onnxruntime)
# every symbol it needs found at link time (in this runtime or the system's), and 16 KB pages
target_link_options(onnxruntime4j_jni PRIVATE "-Wl,--no-undefined" "-Wl,-z,max-page-size=16384")
