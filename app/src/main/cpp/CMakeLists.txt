cmake_minimum_required(VERSION 3.22.1)
project(clydevibe C)

add_library(clydevibe SHARED pty.c)
target_compile_options(clydevibe PRIVATE -Wall -Wextra -O2)
# Android 15+ devices may use 16 KB pages.
target_link_options(clydevibe PRIVATE -Wl,-z,max-page-size=16384)
