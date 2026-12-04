cmake_minimum_required(VERSION 3.22.1)
project(linkbridge LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(linkbridge SHARED LinkBridge.cpp UsbAudio.cpp Stretch.cpp)
# Варпинг: Signalsmith Stretch (MIT, header-only). Всегда с оптимизацией — иначе в debug в 10 раз медленнее.
target_include_directories(linkbridge PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/signalsmith)
set_source_files_properties(Stretch.cpp PROPERTIES COMPILE_OPTIONS "-O3;-ffast-math")
target_compile_options(linkbridge PRIVATE -O2 -Wall)
# Ableton Link (header-only, GPLv2+): playback-live/third_party/link
include(${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/link/AbletonLinkConfig.cmake)
target_compile_definitions(linkbridge PRIVATE LINK_PLATFORM_LINUX=1)
target_link_libraries(linkbridge Ableton::Link log android)
target_link_options(linkbridge PRIVATE "-Wl,-z,max-page-size=16384")
