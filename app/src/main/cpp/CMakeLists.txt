cmake_minimum_required(VERSION 3.22.1)
project(legado_wasm C ASM)

set(WAMR_PINNED_COMMIT "0fa421193212b3fb45c7f59ec53662cc2851fcc7")
set(WAMR_SOURCE_DIR "$ENV{WAMR_SOURCE_DIR}" CACHE PATH "Path to pinned WAMR checkout")
if(NOT WAMR_SOURCE_DIR)
    message(FATAL_ERROR "WAMR_SOURCE_DIR must point to WAMR-2.4.6 (${WAMR_PINNED_COMMIT}); run ensure-wamr.sh first")
endif()
if(NOT EXISTS "${WAMR_SOURCE_DIR}/core/iwasm/include/wasm_export.h")
    message(FATAL_ERROR "Invalid WAMR source tree: ${WAMR_SOURCE_DIR}")
endif()
execute_process(
    COMMAND git -C "${WAMR_SOURCE_DIR}" rev-parse HEAD
    OUTPUT_VARIABLE WAMR_ACTUAL_COMMIT
    OUTPUT_STRIP_TRAILING_WHITESPACE
    RESULT_VARIABLE WAMR_GIT_RESULT
)
if(NOT WAMR_GIT_RESULT EQUAL 0 OR NOT WAMR_ACTUAL_COMMIT STREQUAL WAMR_PINNED_COMMIT)
    message(FATAL_ERROR "WAMR must be pinned to ${WAMR_PINNED_COMMIT}, found '${WAMR_ACTUAL_COMMIT}'")
endif()

if(ANDROID)
    if(ANDROID_ABI STREQUAL "arm64-v8a")
        set(WAMR_BUILD_TARGET "AARCH64")
    elseif(ANDROID_ABI STREQUAL "armeabi-v7a")
        set(WAMR_BUILD_TARGET "ARM")
    elseif(ANDROID_ABI STREQUAL "x86_64")
        set(WAMR_BUILD_TARGET "X86_64")
    else()
        message(FATAL_ERROR "Unsupported Android ABI: ${ANDROID_ABI}")
    endif()
    set(WAMR_BUILD_PLATFORM android)
    set(WAMR_PLATFORM_LINK_LIBS android log)
else()
    set(WAMR_BUILD_PLATFORM linux)
    if(NOT JAVA_HOME)
        message(FATAL_ERROR "JAVA_HOME is required to build the host JNI test library")
    endif()
    string(TOLOWER "${CMAKE_SYSTEM_NAME}" JNI_PLATFORM_DIR)
    if(CMAKE_SYSTEM_PROCESSOR MATCHES "^(aarch64|arm64)")
        set(WAMR_BUILD_TARGET AARCH64)
    elseif(CMAKE_SIZEOF_VOID_P EQUAL 8)
        set(WAMR_BUILD_TARGET X86_64)
    elseif(CMAKE_SIZEOF_VOID_P EQUAL 4)
        set(WAMR_BUILD_TARGET X86_32)
    else()
        message(FATAL_ERROR "Unsupported host architecture: ${CMAKE_SYSTEM_PROCESSOR}")
    endif()
    set(WAMR_PLATFORM_LINK_LIBS pthread dl)
endif()

# One deliberately small runtime: Fast Interpreter only. Do not enable WASI,
# either guest threading proposal, shared memory, AOT/JIT, or any libc.
set(WAMR_BUILD_INTERP 1)
set(WAMR_BUILD_FAST_INTERP 1)
set(WAMR_BUILD_AOT 0)
set(WAMR_BUILD_JIT 0)
set(WAMR_BUILD_FAST_JIT 0)
set(WAMR_BUILD_LIBC_BUILTIN 0)
set(WAMR_BUILD_LIBC_WASI 0)
set(WAMR_BUILD_LIBC_UVWASI 0)
set(WAMR_BUILD_LIBC_EMCC 0)
set(WAMR_BUILD_LIB_PTHREAD 0)
set(WAMR_BUILD_LIB_WASI_THREADS 0)
set(WAMR_BUILD_SHARED_MEMORY 0)
set(WAMR_BUILD_THREAD_MGR 1)
set(WAMR_BUILD_INSTRUCTION_METERING 1)
set(WAMR_BUILD_BULK_MEMORY 1)
set(WAMR_BUILD_REF_TYPES 1)
# WAMR's POSIX hardware-boundary implementation installs a process-wide
# SIGSEGV/SIGBUS handler and reserves large virtual-address ranges. That is
# incompatible with HotSpot/ART, which uses SIGSEGV for implicit null checks
# and safepoint polling. Disable *all* hardware bounds checks for both host
# JNI tests and Android; explicit WAMR bounds checks remain enabled.
set(WAMR_DISABLE_HW_BOUND_CHECK 1)
# Multi-value is part of WAMR 2.4.6's fixed core configuration; this release
# exposes no WAMR_BUILD_MULTI_VALUE toggle.
set(WAMR_BUILD_MULTI_MEMORY 0)
set(WAMR_BUILD_MEMORY64 0)
set(WAMR_CONFIGURABLE_BOUNDS_CHECKS 0)
set(WAMR_BUILD_PLATFORM "${WAMR_BUILD_PLATFORM}")
set(WAMR_ROOT_DIR "${WAMR_SOURCE_DIR}")
include("${WAMR_ROOT_DIR}/build-scripts/runtime_lib.cmake")

add_library(legado_wasm SHARED wasm_jni.c ${WAMR_RUNTIME_LIB_SOURCE})
if(NOT ANDROID)
    target_include_directories(legado_wasm PRIVATE
        "${JAVA_HOME}/include"
        "${JAVA_HOME}/include/${JNI_PLATFORM_DIR}"
    )
endif()
set_target_properties(legado_wasm PROPERTIES
    OUTPUT_NAME legado_wasm
    POSITION_INDEPENDENT_CODE ON
    C_VISIBILITY_PRESET hidden
    VISIBILITY_INLINES_HIDDEN ON
)
# WAMR's POSIX stack-guard initializer is disabled above because JNI runs on
# VM-owned threads; guest call-stack depth remains bounded at instantiation.
target_compile_options(legado_wasm PRIVATE -fvisibility=hidden -ffunction-sections -fdata-sections)
target_link_options(legado_wasm PRIVATE -Wl,--gc-sections -Wl,-z,noexecstack)
if(CMAKE_BUILD_TYPE STREQUAL "Release")
    target_compile_options(legado_wasm PRIVATE -Os)
    target_link_options(legado_wasm PRIVATE -Wl,--strip-all)
endif()
target_link_libraries(legado_wasm PRIVATE ${WAMR_PLATFORM_LINK_LIBS} m)
