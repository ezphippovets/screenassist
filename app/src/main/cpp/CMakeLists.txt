cmake_minimum_required(VERSION 3.18)
project(touch_helper CXX)

add_executable(touch_helper touch_helper.cpp)
target_compile_options(touch_helper PRIVATE -O2 -Wall)
target_link_libraries(touch_helper PRIVATE log)
