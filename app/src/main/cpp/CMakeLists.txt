cmake_minimum_required(VERSION 3.22.1)
project("motion_core" LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Enforce 16 KB page-size alignment on arm64-v8a
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,-z,max-page-size=16384")

# Allow NDK CMake toolchain to locate custom-built OpenCV outside the NDK sysroot
set(CMAKE_FIND_ROOT_PATH_MODE_PACKAGE BOTH)
set(CMAKE_FIND_ROOT_PATH_MODE_LIBRARY BOTH)
set(CMAKE_FIND_ROOT_PATH_MODE_INCLUDE BOTH)

find_package(OpenCV REQUIRED NO_CMAKE_FIND_ROOT_PATH COMPONENTS
    core
    imgproc
    imgcodecs
    video
    calib3d
    features2d
    flann
    photo
    ximgproc
    videostab
)

if(NOT EXISTS "${EIGEN3_INCLUDE_DIR}/Eigen/Core")
    message(FATAL_ERROR "Eigen3 headers not found at EIGEN3_INCLUDE_DIR=${EIGEN3_INCLUDE_DIR}")
endif()

add_library(motion_core SHARED
    motion_core.cpp
)

target_include_directories(motion_core PRIVATE
    ${OpenCV_INCLUDE_DIRS}
    ${EIGEN3_INCLUDE_DIR}
)

target_compile_options(motion_core PRIVATE
    -O3
    -march=armv8.2-a+fp16+dotprod
    -ffast-math
)

find_library(log-lib log)
find_library(android-lib android)
find_library(gles3-lib GLESv3)
find_library(egl-lib EGL)

target_link_libraries(motion_core
    ${OpenCV_LIBS}
    ${gles3-lib}
    ${egl-lib}
    ${android-lib}
    ${log-lib}
)
