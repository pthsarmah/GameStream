cmake_minimum_required(VERSION 3.22.1)

project("gamestream")

add_library(${CMAKE_PROJECT_NAME} SHARED
    native-lib.cpp
    frame_assembler.cpp
    stream_pipeline.cpp)

target_link_libraries(${CMAKE_PROJECT_NAME}
    android
    mediandk
    log)
