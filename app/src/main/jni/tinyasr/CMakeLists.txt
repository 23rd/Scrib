# Only enabled by the explicitly requested withTinyAsr Gradle property.
find_program(CARGO_EXECUTABLE NAMES cargo REQUIRED)
if (ANDROID_ABI STREQUAL "arm64-v8a")
    set(rust_target aarch64-linux-android)
elseif (ANDROID_ABI STREQUAL "armeabi-v7a")
    set(rust_target armv7-linux-androideabi)
elseif (ANDROID_ABI STREQUAL "x86_64")
    set(rust_target x86_64-linux-android)
elseif (ANDROID_ABI STREQUAL "x86")
    set(rust_target i686-linux-android)
else ()
    message(FATAL_ERROR "Unsupported tinyasr Android ABI: ${ANDROID_ABI}")
endif ()

set(tinyasr_rustflags "-Crelocation-model=pic")
# NDK r21+ enables NEON by default, and all Android devices shipped with
# API 21 or later have it. The Rust ARMv7 target does not enable it by default.
if (ANDROID_ABI STREQUAL "armeabi-v7a")
    string(APPEND tinyasr_rustflags " -Ctarget-feature=+neon")
endif ()

set(vendor "${CMAKE_CURRENT_SOURCE_DIR}/vendor")
set(cargo_dir "${CMAKE_CURRENT_BINARY_DIR}/cargo")
set(archive "${cargo_dir}/${rust_target}/release/libtinyasr.a")
file(GLOB_RECURSE rust_sources CONFIGURE_DEPENDS "${vendor}/src/*.rs")
add_custom_command(OUTPUT "${archive}"
    COMMAND "${CMAKE_COMMAND}" -E env "CARGO_TARGET_DIR=${cargo_dir}"
        "RUSTFLAGS=${tinyasr_rustflags}"
        "${CARGO_EXECUTABLE}" build --release --offline --locked --features c-api --target "${rust_target}"
    WORKING_DIRECTORY "${vendor}"
    DEPENDS ${rust_sources} "${vendor}/Cargo.toml" "${vendor}/Cargo.lock"
    VERBATIM)
add_custom_target(tinyasr_archive DEPENDS "${archive}")
add_library(tinyasr_rust STATIC IMPORTED)
set_target_properties(tinyasr_rust PROPERTIES IMPORTED_LOCATION "${archive}")
add_dependencies(tinyasr_rust tinyasr_archive)

add_library(scrib_tinyasr SHARED tinyasr_jni.cpp)
target_compile_features(scrib_tinyasr PRIVATE cxx_std_17)
target_include_directories(scrib_tinyasr PRIVATE "${vendor}/include")
set_target_properties(scrib_tinyasr PROPERTIES CXX_VISIBILITY_PRESET hidden VISIBILITY_INLINES_HIDDEN ON)
target_link_options(scrib_tinyasr PRIVATE "-Wl,--gc-sections" "-Wl,--exclude-libs,ALL")
target_link_libraries(scrib_tinyasr PRIVATE tinyasr_rust z dl m log)
