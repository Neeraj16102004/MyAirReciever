cmake_minimum_required(VERSION 3.22.1)
project(myairreceiver_native C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 14)

set(THIRD_PARTY_DIR "${CMAKE_CURRENT_SOURCE_DIR}/third_party")
set(UXPLAY_LIB_DIR "${THIRD_PARTY_DIR}/UxPlay/lib")
set(LIBPLIST_DIR "${THIRD_PARTY_DIR}/libplist")
set(ALAC_DIR "${THIRD_PARTY_DIR}/alac/codec")
set(OPENSSL_DIR "${THIRD_PARTY_DIR}/openssl-android/${ANDROID_ABI}")

# ---------------------------------------------------------------------------
# OpenSSL 3.0.15 static libcrypto.a (pre-cross-compiled per ABI with NDK r25c)
# ---------------------------------------------------------------------------
add_library(crypto STATIC IMPORTED)
set_target_properties(crypto PROPERTIES
    IMPORTED_LOCATION "${OPENSSL_DIR}/lib/libcrypto.a"
    INTERFACE_INCLUDE_DIRECTORIES "${OPENSSL_DIR}/include"
)

# ---------------------------------------------------------------------------
# libplist (pure C static build, no autoconf needed)
# ---------------------------------------------------------------------------
set(LIBPLIST_SOURCES
    "${LIBPLIST_DIR}/libcnary/node.c"
    "${LIBPLIST_DIR}/libcnary/node_list.c"
    "${LIBPLIST_DIR}/src/base64.c"
    "${LIBPLIST_DIR}/src/bplist.c"
    "${LIBPLIST_DIR}/src/bytearray.c"
    "${LIBPLIST_DIR}/src/common.c"
    "${LIBPLIST_DIR}/src/hashtable.c"
    "${LIBPLIST_DIR}/src/jplist.c"
    "${LIBPLIST_DIR}/src/jsmn.c"
    "${LIBPLIST_DIR}/src/oplist.c"
    "${LIBPLIST_DIR}/src/out-default.c"
    "${LIBPLIST_DIR}/src/out-limd.c"
    "${LIBPLIST_DIR}/src/out-plutil.c"
    "${LIBPLIST_DIR}/src/plist.c"
    "${LIBPLIST_DIR}/src/ptrarray.c"
    "${LIBPLIST_DIR}/src/time64.c"
    "${LIBPLIST_DIR}/src/xplist.c"
)

add_library(plist STATIC ${LIBPLIST_SOURCES})
target_include_directories(plist
    PUBLIC
        "${LIBPLIST_DIR}/include"
    PRIVATE
        "${LIBPLIST_DIR}/src"
        "${LIBPLIST_DIR}/libcnary/include"
)
target_compile_definitions(plist PRIVATE
    LIBPLIST_STATIC
    PACKAGE_VERSION="2.6.0"
    HAVE_STRNDUP=1
    HAVE_MEMMEM=1
    HAVE_LOCALTIME_R=1
    HAVE_GMTIME_R=1
    HAVE_STRPTIME=1
)
target_compile_options(plist PRIVATE -O2 -fPIC -Wno-unused-parameter -Wno-sign-compare)

# ---------------------------------------------------------------------------
# UxPlay bundled submodules (llhttp, playfair, fairplay_v2)
# ---------------------------------------------------------------------------
add_library(llhttp STATIC
    "${UXPLAY_LIB_DIR}/llhttp/api.c"
    "${UXPLAY_LIB_DIR}/llhttp/http.c"
    "${UXPLAY_LIB_DIR}/llhttp/llhttp.c"
)
target_include_directories(llhttp PUBLIC "${UXPLAY_LIB_DIR}/llhttp")
target_compile_options(llhttp PRIVATE -O2 -fPIC)

add_library(playfair STATIC
    "${UXPLAY_LIB_DIR}/playfair/hand_garble.c"
    "${UXPLAY_LIB_DIR}/playfair/modified_md5.c"
    "${UXPLAY_LIB_DIR}/playfair/omg_hax.c"
    "${UXPLAY_LIB_DIR}/playfair/playfair.c"
    "${UXPLAY_LIB_DIR}/playfair/sap_hash.c"
)
target_include_directories(playfair PUBLIC "${UXPLAY_LIB_DIR}/playfair")
target_compile_options(playfair PRIVATE -O2 -fPIC)

add_library(fairplay_v2 STATIC
    "${UXPLAY_LIB_DIR}/fairplay_v2/fairplay_v2.c"
)
target_include_directories(fairplay_v2 PUBLIC "${UXPLAY_LIB_DIR}/fairplay_v2")
target_compile_definitions(fairplay_v2 PUBLIC OPENSSL_API_COMPAT=0x10101000L)
target_link_libraries(fairplay_v2 PUBLIC crypto)
target_compile_options(fairplay_v2 PRIVATE -O2 -fPIC)

# ---------------------------------------------------------------------------
# UxPlay core AirPlay/RAOP library (GPLv3) + API 19 dnssd bridge
# ---------------------------------------------------------------------------
set(UXPLAY_CORE_SOURCES
    "${UXPLAY_LIB_DIR}/airplay_video.c"
    "${UXPLAY_LIB_DIR}/byteutils.c"
    "${UXPLAY_LIB_DIR}/compat.c"
    "${UXPLAY_LIB_DIR}/crypto.c"
    "${UXPLAY_LIB_DIR}/dnssd.c"
    "${UXPLAY_LIB_DIR}/fairplay_playfair.c"
    "${UXPLAY_LIB_DIR}/http_request.c"
    "${UXPLAY_LIB_DIR}/http_response.c"
    "${UXPLAY_LIB_DIR}/httpd.c"
    "${UXPLAY_LIB_DIR}/logger.c"
    "${UXPLAY_LIB_DIR}/mirror_buffer.c"
    "${UXPLAY_LIB_DIR}/netutils.c"
    "${UXPLAY_LIB_DIR}/pairing.c"
    "${UXPLAY_LIB_DIR}/raop.c"
    "${UXPLAY_LIB_DIR}/raop_buffer.c"
    "${UXPLAY_LIB_DIR}/raop_ntp.c"
    "${UXPLAY_LIB_DIR}/raop_rtp.c"
    "${UXPLAY_LIB_DIR}/raop_rtp_mirror.c"
    "${UXPLAY_LIB_DIR}/sdp.c"
    "${UXPLAY_LIB_DIR}/srp.c"
    "${UXPLAY_LIB_DIR}/utils.c"
    "${CMAKE_CURRENT_SOURCE_DIR}/dnssd_android_bridge.c"
)

add_library(airplay STATIC ${UXPLAY_CORE_SOURCES})
target_include_directories(airplay PUBLIC
    "${UXPLAY_LIB_DIR}"
    "${UXPLAY_LIB_DIR}/playfair"
    "${UXPLAY_LIB_DIR}/fairplay_v2"
    "${UXPLAY_LIB_DIR}/llhttp"
)
target_compile_definitions(airplay PUBLIC
    STANDALONE
    __STDC_CONSTANT_MACROS
    __STDC_LIMIT_MACROS
    TARGET_POSIX
    _LINUX
    _REENTRANT
    _LARGEFILE64_SOURCE
    _FILE_OFFSET_BITS=64
    NOHOLD
    PLIST_210
    PLIST_230
    OPENSSL_API_COMPAT=0x10101000L
)
target_compile_options(airplay PRIVATE -O2 -fPIC -Wno-unused-parameter -Wno-unused-variable -Wno-sign-compare)
target_link_libraries(airplay PUBLIC
    playfair
    fairplay_v2
    llhttp
    plist
    crypto
    m
)

# ---------------------------------------------------------------------------
# Apple ALAC decoder (Apache-2.0) for AirPlay lossless audio (ct=2)
# ---------------------------------------------------------------------------
add_library(alac STATIC
    "${ALAC_DIR}/ALACBitUtilities.c"
    "${ALAC_DIR}/EndianPortable.c"
    "${ALAC_DIR}/ag_dec.c"
    "${ALAC_DIR}/dp_dec.c"
    "${ALAC_DIR}/matrix_dec.c"
    "${ALAC_DIR}/ALACDecoder.cpp"
)
target_include_directories(alac PUBLIC "${ALAC_DIR}")
target_compile_options(alac PRIVATE -O2 -fPIC -Wno-unused-parameter -Wno-unused-variable -Wno-sign-compare)

# ---------------------------------------------------------------------------
# JNI shared library consumed by Android TV Kotlin code
# ---------------------------------------------------------------------------
add_library(myairreceiver_native SHARED
    "${CMAKE_CURRENT_SOURCE_DIR}/uxplay_jni.cpp"
)
target_include_directories(myairreceiver_native PRIVATE
    "${UXPLAY_LIB_DIR}"
    "${ALAC_DIR}"
)
target_link_libraries(myairreceiver_native
    airplay
    alac
    log
    android
)
