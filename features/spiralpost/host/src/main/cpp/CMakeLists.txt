# Copyright 2026 the Spiral authors.
# SPDX-License-Identifier: AGPL-3.0-or-later
cmake_minimum_required(VERSION 3.22)
project(spiralpostsfilter C)
add_library(spiralpostsfilter SHARED spiral_posts_filter.c)
# No folder of the machine that built it in the library, stripped or not: debug information and __FILE__ name the source, the build
# folder and the NDK by short relative names, so that a build from any checkout is the same.
target_compile_options(spiralpostsfilter PRIVATE -Wall -Wextra -Werror -O2
    "-ffile-prefix-map=${CMAKE_SOURCE_DIR}=."
    "-ffile-prefix-map=${CMAKE_BINARY_DIR}=build"
    "-ffile-prefix-map=${ANDROID_NDK}=ndk")
target_link_options(spiralpostsfilter PRIVATE "-Wl,-z,max-page-size=16384")
