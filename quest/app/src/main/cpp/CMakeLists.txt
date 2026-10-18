# SPDX-License-Identifier: LicenseRef-AGPL-3.0-only-OpenSSL

cmake_minimum_required(VERSION 3.22.1)
project(rps C CXX)

# the streaming engine: libchiaki from chiaki-ng/ at the top of the repo (the Gradle arguments turn its apps and tests off)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../../../../../chiaki-ng chiaki-ng)

# chiaki-ng's Android JNI glue (low latency video, DualSense haptics) plus the OpenXR screen
set(CMAKE_CXX_STANDARD 14)
add_library(chiaki-jni SHARED chiaki-jni.c log.c video-decoder.c audio-decoder.c audio-output.cpp xr.c)

find_package(oboe REQUIRED CONFIG)
find_package(OpenXR REQUIRED CONFIG)
target_link_libraries(chiaki-jni chiaki-lib oboe::oboe OpenXR::openxr_loader OpenXR::headers log mediandk android EGL GLESv3)
