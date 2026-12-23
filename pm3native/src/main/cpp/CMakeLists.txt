# SPDX-FileCopyrightText: 2026 Tobias Mueller and Feldmark contributors
# SPDX-License-Identifier: AGPL-3.0-or-later
#
# Builds the RRG client library through its own experimental_lib/CMakeLists.txt, with bzip2 and lz4
# from our submodules instead of the downloads that file makes when it cross-compiles.
cmake_minimum_required(VERSION 3.22.1)
project(feldmark_pm3 C CXX)

get_filename_component(ROOT ${CMAKE_CURRENT_SOURCE_DIR}/../../../.. ABSOLUTE)
set(PM3 ${ROOT}/third_party/proxmark3)
set(BZIP2 ${ROOT}/third_party/bzip2)
set(LZ4 ${ROOT}/third_party/lz4/lib)
if (NOT EXISTS ${PM3}/client/experimental_lib/CMakeLists.txt OR NOT EXISTS ${BZIP2}/bzlib.c OR NOT EXISTS ${LZ4}/lz4.c)
    message(FATAL_ERROR "Submodules are missing. Run: git submodule update --init")
endif ()

# Reproducible: no build folder in the libraries, and no build id.
set(REPRODUCIBLE "-ffile-prefix-map=${CMAKE_BINARY_DIR}=build -ffile-prefix-map=${ROOT}=.")
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} ${REPRODUCIBLE}")
set(CMAKE_CXX_FLAGS "${CMAKE_CXX_FLAGS} ${REPRODUCIBLE}")
set(CMAKE_SHARED_LINKER_FLAGS "${CMAKE_SHARED_LINKER_FLAGS} -Wl,--build-id=none")

add_library(bz2_static STATIC
        ${BZIP2}/blocksort.c ${BZIP2}/huffman.c ${BZIP2}/crctable.c ${BZIP2}/randtable.c
        ${BZIP2}/compress.c ${BZIP2}/decompress.c ${BZIP2}/bzlib.c)
target_compile_definitions(bz2_static PRIVATE _FILE_OFFSET_BITS=64)
add_library(lz4_static STATIC ${LZ4}/lz4.c ${LZ4}/lz4hc.c ${LZ4}/lz4frame.c ${LZ4}/xxhash.c)
target_compile_definitions(lz4_static PRIVATE XXH_NAMESPACE=LZ4_)

# The client's generated version file holds `git describe` and the build time. The first depends on
# how much history the clone has. A stand-in for git answers with the pinned commit and its date.
set(ENV{TZ} UTC)
execute_process(COMMAND git -C ${PM3} log -1 --date=format-local:%Y-%m-%d\ %H:%M:%S --format=%H|%cd
        OUTPUT_VARIABLE PM3_HEAD OUTPUT_STRIP_TRAILING_WHITESPACE)
if (NOT PM3_HEAD MATCHES "^([0-9a-f]+)[|](.+)$")
    message(FATAL_ERROR "Cannot read the commit of third_party/proxmark3")
endif ()
string(SUBSTRING ${CMAKE_MATCH_1} 0 9 PM3_COMMIT)
set(PM3_DATE ${CMAKE_MATCH_2})
set_property(GLOBAL PROPERTY RULE_LAUNCH_CUSTOM
        "env PM3_COMMIT=${PM3_COMMIT} \"FORCED_DATE=${PM3_DATE}\" \"PATH=${CMAKE_CURRENT_SOURCE_DIR}/reproducible:$ENV{PATH}\"")

# An empty toolchain name keeps the client from downloading its dependencies. The compiler is set up already.
set(CMAKE_TOOLCHAIN_FILE "")
foreach (option SKIPBT SKIPPYTHON SKIPREADLINE SKIPLINENOISE SKIPGD SKIPPTHREAD SKIPJANSSONSYSTEM SKIPWHEREAMISYSTEM)
    set(${option} 1)
endforeach ()
set(BZIP2_INCLUDE_DIR ${BZIP2} CACHE PATH "" FORCE)
set(BZIP2_LIBRARIES bz2_static)
set(LZ4_INCLUDE_DIRS ${LZ4})
set(LZ4_LIBRARIES lz4_static)
# A variable in the client's generated SWIG wrapper is used in an assert only.
set(CMAKE_C_FLAGS "${CMAKE_C_FLAGS} -Wno-error=unused-but-set-variable")
add_subdirectory(${PM3}/client/experimental_lib pm3 EXCLUDE_FROM_ALL)

# See frames.c, keys.c, repeat.c, and stop.c.
target_sources(pm3rrg_rdv4 PRIVATE ${CMAKE_CURRENT_SOURCE_DIR}/frames.c ${CMAKE_CURRENT_SOURCE_DIR}/keys.c ${CMAKE_CURRENT_SOURCE_DIR}/repeat.c ${CMAKE_CURRENT_SOURCE_DIR}/stop.c)
target_link_options(pm3rrg_rdv4 PRIVATE -Wl,--wrap=WaitForResponseTimeout,--wrap=mf_nested,--wrap=mf_static_nested,--wrap=mfnestedhard,--wrap=SendCommandNG,--wrap=mf_check_keys_fast_skip,--wrap=uart_send,--wrap=uart_receive)

add_library(feldmark_pm3 SHARED bridge.c)
target_include_directories(feldmark_pm3 PRIVATE ${PM3}/client/include ${PM3}/client/src ${PM3}/include ${PM3}/common)
target_compile_options(feldmark_pm3 PRIVATE -Wall -Wextra -Werror -Wno-unused-parameter)
target_link_libraries(feldmark_pm3 PRIVATE pm3rrg_rdv4)
