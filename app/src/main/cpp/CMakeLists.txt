cmake_minimum_required(VERSION 3.22)
project(kestrelhost C CXX)
set(CMAKE_CXX_STANDARD 17)

# RetroAchievements: rcheevos v12.5.0 (MIT), built from its source at the tag, as on the iPhone and the PC.
include(FetchContent)
FetchContent_Declare(rcheevos
    GIT_REPOSITORY https://github.com/RetroAchievements/rcheevos.git
    GIT_TAG 1433173220a7eaede6a9ed7a18e94117be1821e0) # v12.5.0
FetchContent_GetProperties(rcheevos)
if(NOT rcheevos_POPULATED)
    FetchContent_Populate(rcheevos)
endif()
# libchdr (BSD-3-Clause) with its bundled lzma, miniz and zstd, at the Windows app's revision: CHD discs for hashing.
FetchContent_Declare(libchdr
    GIT_REPOSITORY https://github.com/rtissera/libchdr.git
    GIT_TAG 72db197125ab29f1ef3bec4066884ec0e10851c8)
FetchContent_GetProperties(libchdr)
if(NOT libchdr_POPULATED)
    FetchContent_Populate(libchdr)
endif()
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CHDR_WANT_TESTS OFF CACHE BOOL "" FORCE)
set(WITH_SYSTEM_ZLIB OFF CACHE BOOL "" FORCE)
set(WITH_SYSTEM_ZSTD OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
add_subdirectory(${libchdr_SOURCE_DIR} libchdr EXCLUDE_FROM_ALL)
file(GLOB_RECURSE RCHEEVOS_SOURCES ${rcheevos_SOURCE_DIR}/src/*.c)
add_library(kestrelra STATIC ra/kestrel_ra.c ra/kestrel_ra_discs.c ${RCHEEVOS_SOURCES})
target_link_libraries(kestrelra PRIVATE chdr-static z)
target_include_directories(kestrelra PUBLIC ra ${rcheevos_SOURCE_DIR}/include PRIVATE ${rcheevos_SOURCE_DIR}/src ${CMAKE_CURRENT_SOURCE_DIR})
target_compile_definitions(kestrelra PRIVATE RC_CLIENT_SUPPORTS_HASH=1)
target_compile_options(kestrelra PRIVATE -O2 -w)
set_target_properties(kestrelra PROPERTIES C_STANDARD 11 POSITION_INDEPENDENT_CODE ON)

add_library(kestrelhost SHARED host.cpp effect_source.cpp)
target_compile_options(kestrelhost PRIVATE -O2 -Wall)
target_link_options(kestrelhost PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(kestrelhost kestrelra android log EGL GLESv3 aaudio dl)
