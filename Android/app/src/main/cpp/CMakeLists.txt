cmake_minimum_required(VERSION 3.22)
project(lighttouch_android LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(LT_NATIVE_JOBS 2 CACHE STRING "Maximum concurrent native compile/link jobs")
set_property(GLOBAL PROPERTY JOB_POOLS "lt_native=${LT_NATIVE_JOBS}")
set(CMAKE_JOB_POOL_COMPILE lt_native)
set(CMAKE_JOB_POOL_LINK lt_native)
if(NOT EXISTS "${LT_PORTABLE_DIR}/CMakeLists.txt")
    message(FATAL_ERROR "Set -PportableDir to the shared Portable source checkout")
endif()
set(LT_BUILD_TESTS OFF CACHE BOOL "" FORCE)
if(CMAKE_BUILD_TYPE STREQUAL "Debug")
    set(LIGHTTOUCH_ENABLE_DEBUG_QMP ON CACHE BOOL "" FORCE)
else()
    set(LIGHTTOUCH_ENABLE_DEBUG_QMP OFF CACHE BOOL "" FORCE)
endif()
# The guest's proxy (Portable/network) is C++ over OpenSSL 3, and Android ships no OpenSSL: the prefix for the ABI
# being assembled is built once by Android/scripts/build-openssl-android.sh and handed in as -PnetworkDeps. Without
# it nothing below changes and the APK is built exactly as before, with no proxy in it (docs/NETWORK.md).
set(LT_NETWORK_DEPS "" CACHE PATH "Static OpenSSL 3 prefix for the guest's proxy")
if(LT_NETWORK_DEPS)
    if(NOT EXISTS "${LT_NETWORK_DEPS}/include/openssl/ssl.h")
        message(FATAL_ERROR "LT_NETWORK_DEPS=${LT_NETWORK_DEPS} has no include/openssl/ssl.h")
    endif()
    if(NOT EXISTS "${LT_NETWORK_DEPS}/lib/libssl.a" OR NOT EXISTS "${LT_NETWORK_DEPS}/lib/libcrypto.a")
        message(FATAL_ERROR "LT_NETWORK_DEPS=${LT_NETWORK_DEPS} has no libssl.a/libcrypto.a: run Android/scripts/build-openssl-android.sh")
    endif()
    set(LIGHTTOUCH_ENABLE_NETWORK ON CACHE BOOL "" FORCE)
    set(OPENSSL_USE_STATIC_LIBS TRUE)
    set(OPENSSL_INCLUDE_DIR "${LT_NETWORK_DEPS}/include" CACHE PATH "" FORCE)
    set(OPENSSL_SSL_LIBRARY "${LT_NETWORK_DEPS}/lib/libssl.a" CACHE FILEPATH "" FORCE)
    set(OPENSSL_CRYPTO_LIBRARY "${LT_NETWORK_DEPS}/lib/libcrypto.a" CACHE FILEPATH "" FORCE)
endif()
add_subdirectory("${LT_PORTABLE_DIR}" "${CMAKE_BINARY_DIR}/portable")
# The proxy's JNI entry points exist in every build and report whether the proxy itself does (network_jni.cpp), so the
# app can ask instead of crashing on a build without -PnetworkDeps.
add_library(un1box_jni SHARED un1box_jni.cpp network_jni.cpp)
# Optimize all shared runtime/storage/SHA-256 sources and JNI glue in Debug
# (which non-debuggable CI/release APKs also assemble via -Pdebuggable=false)
# without replacing debug symbols/assertion flags or changing Release policy.
if(CMAKE_CXX_COMPILER_ID STREQUAL "GNU" OR
   (CMAKE_CXX_COMPILER_ID STREQUAL "Clang" AND
    CMAKE_CXX_COMPILER_FRONTEND_VARIANT STREQUAL "GNU"))
    set(LT_ANDROID_DEBUG_OPTIMIZATION "$<$<CONFIG:Debug>:-O2>")
    target_compile_options(lighttouch_runtime PRIVATE "${LT_ANDROID_DEBUG_OPTIMIZATION}")
    target_compile_options(un1box_jni PRIVATE "${LT_ANDROID_DEBUG_OPTIMIZATION}")
endif()
target_include_directories(un1box_jni PRIVATE "${LT_PORTABLE_DIR}/include")
target_link_libraries(un1box_jni PRIVATE lighttouch_runtime android log jnigraphics)
if(LT_NETWORK_DEPS)
    # The same C ABI the desktop worker is built against (crates/lighttouch-sys/src/network.cpp), so the app and the
    # Mac/Linux worker drive one implementation of the guest's egress.
    get_filename_component(LT_REPO_ROOT "${LT_PORTABLE_DIR}/.." ABSOLUTE)
    target_sources(un1box_jni PRIVATE "${LT_REPO_ROOT}/crates/lighttouch-sys/src/network.cpp")
    # network/Network.hpp for the backend, and the C ABI header network_jni.cpp and the worker's shim both include.
    target_include_directories(un1box_jni PRIVATE
        "${LT_PORTABLE_DIR}/network"
        "${LT_REPO_ROOT}/crates/lighttouch-sys/src")
    target_compile_definitions(un1box_jni PRIVATE LT_ANDROID_NETWORK=1)
    target_link_libraries(un1box_jni PRIVATE lighttouch_network)
    if(TARGET lighttouch_network)
        # OpenSSL 3 deprecates parts of its own API that the backend still uses on old guests' behalf (legacy TLS for
        # the iPhone 2G's Safari). Those warnings are not this project's to fix, and -Werror would stop the APK.
        target_compile_options(lighttouch_network PRIVATE -Wno-deprecated-declarations)
    endif()
endif()
target_link_options(un1box_jni PRIVATE "-Wl,-z,max-page-size=16384")
# -DLT_ANGLE_PROVIDER=ON comes from the Gradle build when it was given the ANGLE
# provider properties, whatever the variant: the selection route exists exactly in
# an APK that carries the three DSOs (Android/DEBUG-ANGLE.md).
if(LT_ANGLE_PROVIDER)
    target_compile_definitions(un1box_jni PRIVATE LT_ANDROID_ANGLE_PROVIDER=1)
endif()
if(CMAKE_BUILD_TYPE STREQUAL "Debug")
    target_compile_definitions(un1box_jni PRIVATE LT_ANDROID_DEBUG=1)
    target_sources(un1box_jni PRIVATE "${LIGHTTOUCH_QEMU_SOURCE}/contrib/portable/engine-qmp-snapshot.c")
    set_source_files_properties("${LIGHTTOUCH_QEMU_SOURCE}/contrib/portable/engine-qmp-snapshot.c" PROPERTIES COMPILE_DEFINITIONS LIGHTTOUCH_QMP_SNAPSHOT_NO_MAIN=1)
    add_library(lighttouch_probe SHARED tcg_probe.cpp)
    target_link_libraries(lighttouch_probe PRIVATE dl)
    target_link_options(lighttouch_probe PRIVATE "-Wl,-z,max-page-size=16384")
endif()
# Real Bionic engine closure supplied by the backend build, never host glibc libs.
if(NOT EXISTS "${LT_ENGINE_ROOT}/${ANDROID_ABI}/libqemu-arm.so")
    message(FATAL_ERROR "Missing real engine at engineRoot/${ANDROID_ABI}/libqemu-arm.so")
endif()
file(GLOB LT_ENGINE_LIBRARIES "${LT_ENGINE_ROOT}/${ANDROID_ABI}/*.so")
foreach(LT_LIBRARY IN LISTS LT_ENGINE_LIBRARIES)
    get_filename_component(LT_NAME "${LT_LIBRARY}" NAME_WE)
    if(LT_NAME STREQUAL "libc++_shared")
        continue() # AGP packages the same pinned NDK runtime via ANDROID_STL.
    endif()
    add_library("${LT_NAME}" SHARED IMPORTED)
    set_target_properties("${LT_NAME}" PROPERTIES IMPORTED_LOCATION "${LT_LIBRARY}")
    target_link_libraries(un1box_jni PRIVATE "${LT_NAME}")
    if(TARGET lighttouch_probe)
        target_link_libraries(lighttouch_probe PRIVATE "${LT_NAME}")
    endif()
endforeach()
