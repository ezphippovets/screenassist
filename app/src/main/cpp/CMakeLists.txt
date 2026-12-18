cmake_minimum_required(VERSION 3.18)
project(touch_mux CXX)

add_executable(touch_mux touch_mux.cpp)

set_target_properties(touch_mux PROPERTIES
    PREFIX "lib"
    SUFFIX ".so"
)

target_compile_options(touch_mux PRIVATE -O2 -Wall)
target_link_libraries(touch_mux PRIVATE log pthread)
