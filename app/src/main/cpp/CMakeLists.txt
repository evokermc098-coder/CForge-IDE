cmake_minimum_required(VERSION 3.22.1)
project(cforge_pty LANGUAGES CXX)

add_library(cforge_pty SHARED cforge_pty.cpp)
target_link_libraries(cforge_pty log)
