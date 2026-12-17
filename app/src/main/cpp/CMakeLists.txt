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

# 3DS decryption with the player's own aes_keys.txt: the iPhone app's n3ds-crypto (GPL-3.0-or-later, its sources
# unchanged in n3ds-crypto/), on a stand-in for Apple's CommonCrypto (n3ds-crypto/port): the ARMv8 AES instructions where
# the processor has them, plain C where not. Its test files are built only in debug builds, for the self-test.
set(N3DS ${CMAKE_CURRENT_SOURCE_DIR}/n3ds-crypto)
add_library(n3dscrypto STATIC ${N3DS}/n3c_common.c ${N3DS}/n3c_ncch.c ${N3DS}/n3c_inplace.c ${N3DS}/n3c_cia.c
    ${N3DS}/port/kestrel_cc.c ${N3DS}/port/kestrel_cc_arm.c)
target_include_directories(n3dscrypto PRIVATE ${N3DS}/port ${N3DS})
target_compile_definitions(n3dscrypto PRIVATE _FILE_OFFSET_BITS=64)
target_compile_options(n3dscrypto PRIVATE -O2 -Wall -Wno-unused-function)
if(CMAKE_SYSTEM_PROCESSOR MATCHES "aarch64|arm64")
    set_source_files_properties(${N3DS}/port/kestrel_cc_arm.c PROPERTIES COMPILE_OPTIONS "-march=armv8-a+crypto")
endif()
set_target_properties(n3dscrypto PROPERTIES C_STANDARD 11 C_EXTENSIONS ON POSITION_INDEPENDENT_CODE ON)
if(CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_sources(n3dscrypto PRIVATE ${N3DS}/test/n3ds_fixture.c)
    set_source_files_properties(n3ds_jni.cpp PROPERTIES COMPILE_DEFINITIONS KESTREL_N3DS_FIXTURE=1)
endif()

add_library(kestrelhost SHARED host.cpp effect_source.cpp n3ds_jni.cpp chd_sectors.cpp)
target_compile_options(kestrelhost PRIVATE -O2 -Wall)
target_link_options(kestrelhost PRIVATE -Wl,-z,max-page-size=16384)
target_link_libraries(kestrelhost kestrelra n3dscrypto chdr-static android log EGL GLESv3 aaudio dl)
