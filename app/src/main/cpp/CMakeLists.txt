cmake_minimum_required(VERSION 3.22.1)
project(agentterm C)

add_library(agentterm SHARED pty.c)
target_compile_options(agentterm PRIVATE -Wall -Wextra -O2)
# Android 15+ devices may use 16 KB pages.
target_link_options(agentterm PRIVATE -Wl,-z,max-page-size=16384)
