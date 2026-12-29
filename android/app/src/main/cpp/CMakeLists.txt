# Optional NDK / CMake placeholder for native C/C++ decoding or protocol modules.
# Only enable this in android/app/build.gradle if you move past Kotlin MediaCodec/AudioTrack.
cmake_minimum_required(VERSION 3.22.1)
project(myairreceiver_native)

# Example (uncomment once you add jni_bridge.cpp):
# add_library(myairreceiver_native SHARED jni_bridge.cpp)
# find_library(log-lib log)
# target_link_libraries(myairreceiver_native ${log-lib})
