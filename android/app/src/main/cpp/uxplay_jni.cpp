#include <android/log.h>
#include <jni.h>
#include <pthread.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/time.h>

#include <string>

#include "ALACBitUtilities.h"
#include "ALACDecoder.h"
#include "dnssd.h"
#include "logger.h"
#include "raop.h"

#define LOG_TAG "UxPlayJNI"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

JavaVM *g_jvm = nullptr;
jobject g_bridge_obj = nullptr;
pthread_mutex_t g_state_mutex = PTHREAD_MUTEX_INITIALIZER;

raop_t *g_raop = nullptr;
dnssd_t *g_dnssd = nullptr;

// Cached JNI method IDs on AirPlayNativeBridge
jmethodID g_mid_on_mdns_ready = nullptr;
jmethodID g_mid_on_state = nullptr;
jmethodID g_mid_on_video_config = nullptr;
jmethodID g_mid_on_video_frame = nullptr;
jmethodID g_mid_on_video_reset = nullptr;
jmethodID g_mid_on_stats = nullptr;
jmethodID g_mid_on_audio_format = nullptr;
jmethodID g_mid_on_audio_frame = nullptr;
jmethodID g_mid_on_audio_volume = nullptr;
jmethodID g_mid_on_audio_flush = nullptr;

// Reusable direct frame array to avoid per-frame GC allocation at 60 fps on 512 MB RAM
jbyteArray g_frame_buf = nullptr;
int g_frame_buf_cap = 0;

// Reusable audio buffer + ALAC decoder (Apache-2.0) for AirPlay audio (ct=2 -> PCM)
jbyteArray g_audio_buf = nullptr;
int g_audio_buf_cap = 0;
ALACDecoder *g_alac_decoder = nullptr;
uint8_t g_alac_pcm_buf[4096 * 4];
unsigned short g_audio_spf = 352;
// Standard AirPlay ALAC 36-byte magic cookie: 44100 Hz, 16-bit, stereo, spf=352
const uint8_t kAirPlayAlacCookie[36] = {
    0x00, 0x00, 0x00, 0x24, 'a', 'l', 'a', 'c',
    0x00, 0x00, 0x00, 0x00,
    0x00, 0x00, 0x01, 0x60, // frameLength = 352
    0x00,                   // compatibleVersion = 0
    0x10,                   // bitDepth = 16
    0x28, 0x0a, 0x0e,       // pb=40, mb=10, kb=14
    0x02,                   // numChannels = 2
    0x00, 0xff,             // maxRun = 255
    0x00, 0x00, 0x00, 0x00, // maxFrameBytes
    0x00, 0x00, 0x00, 0x00, // avgBitRate
    0x00, 0x00, 0xac, 0x44  // sampleRate = 44100
};

// Live stats
uint64_t g_last_stats_ms = 0;
int g_frame_count = 0;
uint64_t g_byte_count = 0;
std::string g_client_name;

static uint64_t now_ms() {
    struct timeval tv;
    gettimeofday(&tv, nullptr);
    return (uint64_t) tv.tv_sec * 1000ULL + (uint64_t) tv.tv_usec / 1000ULL;
}

class ScopedJniEnv {
public:
    ScopedJniEnv() : env_(nullptr), attached_(false) {
        if (!g_jvm) return;
        int rc = g_jvm->GetEnv(reinterpret_cast<void **>(&env_), JNI_VERSION_1_6);
        if (rc == JNI_EDETACHED) {
            if (g_jvm->AttachCurrentThread(&env_, nullptr) == JNI_OK) {
                attached_ = true;
            } else {
                env_ = nullptr;
            }
        }
    }

    ~ScopedJniEnv() {
        if (attached_ && g_jvm) {
            g_jvm->DetachCurrentThread();
        }
    }

    JNIEnv *get() const { return env_; }

private:
    JNIEnv *env_;
    bool attached_;
};

static bool parse_mac_bytes(const char *mac_str, char out_bytes[6]) {
    unsigned int b[6] = {0};
    if (sscanf(mac_str, "%x:%x:%x:%x:%x:%x",
               &b[0], &b[1], &b[2], &b[3], &b[4], &b[5]) != 6) {
        return false;
    }
    for (int i = 0; i < 6; i++) {
        out_bytes[i] = static_cast<char>(b[i] & 0xFF);
    }
    return true;
}

static void emit_state(const char *state, const char *client_name) {
    if (!g_bridge_obj || !g_mid_on_state) return;
    ScopedJniEnv scoped;
    JNIEnv *env = scoped.get();
    if (!env) return;
    jstring jstate = env->NewStringUTF(state ? state : "IDLE");
    jstring jclient = client_name ? env->NewStringUTF(client_name) : nullptr;
    env->CallVoidMethod(g_bridge_obj, g_mid_on_state, jstate, jclient);
    if (jstate) env->DeleteLocalRef(jstate);
    if (jclient) env->DeleteLocalRef(jclient);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

static void cb_log(void *cls, int level, const char *msg) {
    (void) cls;
    if (!msg) return;
    int prio = ANDROID_LOG_INFO;
    if (level <= LOGGER_ERR) prio = ANDROID_LOG_ERROR;
    else if (level == LOGGER_WARNING) prio = ANDROID_LOG_WARN;
    else if (level >= LOGGER_DEBUG) prio = ANDROID_LOG_DEBUG;
    __android_log_print(prio, "UxPlay", "%s", msg);
}

static void cb_conn_init(void *cls) {
    (void) cls;
    LOGI("AirPlay client connected");
    emit_state("CONNECTED", g_client_name.empty() ? nullptr : g_client_name.c_str());
}

static void cb_conn_destroy(void *cls) {
    (void) cls;
    LOGI("AirPlay client disconnected");
    g_client_name.clear();
    emit_state("ADVERTISING", nullptr);
}

static void cb_report_client_request(void *cls, char *deviceid, char *model, char *name, bool *admit) {
    (void) cls;
    (void) deviceid;
    (void) model;
    if (admit) *admit = true;
    if (name && name[0] != '\0') {
        g_client_name = name;
        LOGI("Client request from '%s' (%s)", name, model ? model : "unknown");
    }
    emit_state("CONNECTED", g_client_name.empty() ? nullptr : g_client_name.c_str());
}

static int cb_video_set_codec_and_size(void *cls,
                                       video_codec_t codec,
                                       unsigned short width_source,
                                       unsigned short height_source,
                                       unsigned short x_offset,
                                       unsigned short y_offset,
                                       unsigned short width,
                                       unsigned short height) {
    (void) cls;
    (void) x_offset;
    (void) y_offset;
    // Boost mirror receive/decrypt thread to display priority (nice -4) on low-power TVs
    setpriority(PRIO_PROCESS, 0, -4);

    int is_h265 = (codec == VIDEO_CODEC_H265) ? 1 : 0;
    int w = width > 0 ? width : (width_source > 0 ? width_source : 1280);
    int h = height > 0 ? height : (height_source > 0 ? height_source : 720);
    LOGI("Video codec=%s source=%ux%u display=%dx%d",
         is_h265 ? "H.265" : "H.264", width_source, height_source, w, h);

    if (g_bridge_obj && g_mid_on_video_config) {
        ScopedJniEnv scoped;
        JNIEnv *env = scoped.get();
        if (env) {
            env->CallVoidMethod(g_bridge_obj, g_mid_on_video_config,
                                static_cast<jboolean>(is_h265), w, h);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }
    emit_state("STREAMING", g_client_name.empty() ? nullptr : g_client_name.c_str());
    return 0;
}

static void cb_video_process(void *cls, raop_ntp_t *ntp, video_decode_struct *data) {
    (void) cls;
    (void) ntp;
    if (!data || !data->data || data->data_len <= 0) return;
    if (!g_bridge_obj || !g_mid_on_video_frame) return;

    ScopedJniEnv scoped;
    JNIEnv *env = scoped.get();
    if (!env) return;

    // Convert NTP remote time (microseconds) for MediaCodec PTS
    jlong pts_us = static_cast<jlong>(data->ntp_time_remote);

    if (!g_frame_buf || g_frame_buf_cap < data->data_len) {
        if (g_frame_buf) {
            env->DeleteGlobalRef(g_frame_buf);
            g_frame_buf = nullptr;
        }
        int new_cap = (data->data_len < 256 * 1024) ? (256 * 1024) : (data->data_len + 64 * 1024);
        jbyteArray local = env->NewByteArray(new_cap);
        if (!local) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            return;
        }
        g_frame_buf = reinterpret_cast<jbyteArray>(env->NewGlobalRef(local));
        env->DeleteLocalRef(local);
        g_frame_buf_cap = new_cap;
    }

    env->SetByteArrayRegion(g_frame_buf, 0, data->data_len,
                            reinterpret_cast<const jbyte *>(data->data));
    env->CallVoidMethod(g_bridge_obj, g_mid_on_video_frame,
                        g_frame_buf, static_cast<jint>(data->data_len),
                        static_cast<jboolean>(data->is_h265), pts_us);
    if (env->ExceptionCheck()) env->ExceptionClear();

    // Emit stats once per second
    g_frame_count++;
    g_byte_count += static_cast<uint64_t>(data->data_len);
    uint64_t t = now_ms();
    if (g_last_stats_ms == 0) {
        g_last_stats_ms = t;
    } else if (t - g_last_stats_ms >= 1000ULL) {
        double dt = static_cast<double>(t - g_last_stats_ms) / 1000.0;
        int fps = static_cast<int>((g_frame_count / dt) + 0.5);
        int kbps = static_cast<int>(((g_byte_count * 8.0) / dt) / 1000.0);
        g_frame_count = 0;
        g_byte_count = 0;
        g_last_stats_ms = t;
        LOGI("Video RX stats: %d fps, %d kbps", fps, kbps);
        if (g_mid_on_stats) {
            env->CallVoidMethod(g_bridge_obj, g_mid_on_stats, fps, kbps);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }
}

static void cb_video_reset(void *cls, reset_type_t reset_type) {
    (void) cls;
    LOGI("Video reset type=%d", static_cast<int>(reset_type));
    if (g_bridge_obj && g_mid_on_video_reset) {
        ScopedJniEnv scoped;
        JNIEnv *env = scoped.get();
        if (env) {
            env->CallVoidMethod(g_bridge_obj, g_mid_on_video_reset);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }
    if (reset_type == RESET_TYPE_RTP_SHUTDOWN || reset_type == RESET_TYPE_NOHOLD) {
        emit_state("ADVERTISING", nullptr);
    }
}

static void ensure_alac_decoder() {
    if (g_alac_decoder) return;
    g_alac_decoder = new ALACDecoder();
    uint8_t cookie_copy[sizeof(kAirPlayAlacCookie)];
    memcpy(cookie_copy, kAirPlayAlacCookie, sizeof(kAirPlayAlacCookie));
    int32_t err = g_alac_decoder->Init(cookie_copy, sizeof(cookie_copy));
    if (err != 0) {
        LOGE("ALACDecoder::Init failed: %d", err);
        delete g_alac_decoder;
        g_alac_decoder = nullptr;
    } else {
        LOGI("ALACDecoder initialized (44100 Hz, 16-bit stereo, spf=%u)",
             g_alac_decoder->mConfig.frameLength);
    }
}

static void push_audio_bytes(JNIEnv *env, int ct, const uint8_t *bytes, int len, jlong pts_us) {
    if (!env || !g_bridge_obj || !g_mid_on_audio_frame || !bytes || len <= 0) return;
    if (!g_audio_buf || g_audio_buf_cap < len) {
        if (g_audio_buf) {
            env->DeleteGlobalRef(g_audio_buf);
            g_audio_buf = nullptr;
        }
        int new_cap = (len < 16384) ? 16384 : (len + 4096);
        jbyteArray local = env->NewByteArray(new_cap);
        if (!local) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            return;
        }
        g_audio_buf = reinterpret_cast<jbyteArray>(env->NewGlobalRef(local));
        env->DeleteLocalRef(local);
        g_audio_buf_cap = new_cap;
    }
    env->SetByteArrayRegion(g_audio_buf, 0, len, reinterpret_cast<const jbyte *>(bytes));
    env->CallVoidMethod(g_bridge_obj, g_mid_on_audio_frame,
                        static_cast<jint>(ct), g_audio_buf, static_cast<jint>(len), pts_us);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

static void cb_audio_process(void *cls, raop_ntp_t *ntp, audio_decode_struct *data) {
    (void) cls;
    (void) ntp;
    if (!data || !data->data || data->data_len <= 0) return;
    if (!g_bridge_obj || !g_mid_on_audio_frame) return;

    // Skip AirPlay 4-byte "no-data" silent keepalive packets
    if (data->data_len == 4 &&
        data->data[0] == 0x00 && data->data[1] == 0x68 &&
        data->data[2] == 0x34 && data->data[3] == 0x00) {
        return;
    }

    ScopedJniEnv scoped;
    JNIEnv *env = scoped.get();
    if (!env) return;

    jlong pts_us = static_cast<jlong>(data->ntp_time_remote);
    int ct = static_cast<int>(data->ct);

    if (ct == 2) {
        // Decode ALAC -> 16-bit LE stereo PCM right in native code
        ensure_alac_decoder();
        if (!g_alac_decoder) return;
        BitBuffer bits;
        BitBufferInit(&bits, data->data, static_cast<uint32_t>(data->data_len));
        uint32_t out_samples = 0;
        uint32_t expected_samples = g_alac_decoder->mConfig.frameLength;
        if (expected_samples == 0 || expected_samples > 4096) expected_samples = 352;
        int32_t status = g_alac_decoder->Decode(&bits, g_alac_pcm_buf, expected_samples, 2, &out_samples);
        if (status == 0 && out_samples > 0) {
            int pcm_bytes = static_cast<int>(out_samples * 2 * 2); // stereo * 16-bit
            push_audio_bytes(env, /*ct=PCM*/ 1, g_alac_pcm_buf, pcm_bytes, pts_us);
        }
    } else {
        // PCM (1), AAC-LC (4), or AAC-ELD (8) handled by Kotlin AudioPlayerController
        push_audio_bytes(env, ct, data->data, data->data_len, pts_us);
    }
}

static void cb_mirror_video_running(void *cls, bool is_running) {
    (void) cls;
    LOGI("Mirror video running=%d", is_running ? 1 : 0);
    if (is_running) {
        emit_state("STREAMING", g_client_name.empty() ? nullptr : g_client_name.c_str());
    } else {
        emit_state("ADVERTISING", nullptr);
    }
}

static void cb_audio_set_progress(void *cls, uint32_t *start, uint32_t *curr, uint32_t *end) {
    (void) cls; (void) start; (void) curr; (void) end;
}

static void cb_audio_get_format(void *cls, unsigned char *ct, unsigned short *spf,
                                bool *usingScreen, bool *isMedia, uint64_t *audioFormat) {
    (void) cls;
    if (ct && spf) {
        g_audio_spf = *spf > 0 ? *spf : 352;
        LOGI("Audio format ct=%u spf=%u screen=%d media=%d fmt=0x%llx",
             *ct, *spf, usingScreen ? *usingScreen : 0, isMedia ? *isMedia : 0,
             audioFormat ? (unsigned long long) *audioFormat : 0ULL);
        if (g_bridge_obj && g_mid_on_audio_format) {
            ScopedJniEnv scoped;
            JNIEnv *env = scoped.get();
            if (env) {
                env->CallVoidMethod(g_bridge_obj, g_mid_on_audio_format,
                                    static_cast<jint>(*ct), static_cast<jint>(g_audio_spf));
                if (env->ExceptionCheck()) env->ExceptionClear();
            }
        }
    }
}

static double cb_audio_set_client_volume(void *cls) {
    (void) cls;
    return 0.0;
}

static void cb_conn_feedback(void *cls) {
    (void) cls;
    // Required by UxPlay raop_handler_feedback (called every ~2s heartbeat with no null check).
}

static void cb_conn_reset(void *cls, int reason) {
    (void) cls;
    LOGI("Connection reset reason=%d", reason);
    g_client_name.clear();
    emit_state("ADVERTISING", nullptr);
}

static void cb_video_pause(void *cls) {
    (void) cls;
}

static void cb_video_resume(void *cls) {
    (void) cls;
}

static void cb_video_flush(void *cls) {
    (void) cls;
    if (g_bridge_obj && g_mid_on_video_reset) {
        ScopedJniEnv scoped;
        JNIEnv *env = scoped.get();
        if (env) {
            env->CallVoidMethod(g_bridge_obj, g_mid_on_video_reset);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }
}

static void cb_audio_flush(void *cls) {
    (void) cls;
    if (g_bridge_obj && g_mid_on_audio_flush) {
        ScopedJniEnv scoped;
        JNIEnv *env = scoped.get();
        if (env) {
            env->CallVoidMethod(g_bridge_obj, g_mid_on_audio_flush);
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }
}

static void cb_audio_set_volume(void *cls, float volume) {
    (void) cls;
    if (g_bridge_obj && g_mid_on_audio_volume) {
        ScopedJniEnv scoped;
        JNIEnv *env = scoped.get();
        if (env) {
            env->CallVoidMethod(g_bridge_obj, g_mid_on_audio_volume, static_cast<jfloat>(volume));
            if (env->ExceptionCheck()) env->ExceptionClear();
        }
    }
}
static void cb_audio_set_metadata(void *cls, const void *buffer, int buflen) {
    (void) cls; (void) buffer; (void) buflen;
}
static void cb_audio_set_coverart(void *cls, const void *buffer, int buflen) {
    (void) cls; (void) buffer; (void) buflen;
}
static void cb_audio_stop_coverart_rendering(void *cls) { (void) cls; }
static void cb_audio_remote_control_id(void *cls, const char *dacp_id, const char *active_remote) {
    (void) cls; (void) dacp_id; (void) active_remote;
}

static void stop_locked(JNIEnv *env) {
    if (g_dnssd) {
        dnssd_unregister(g_dnssd);
    }
    if (g_raop) {
        raop_stop_httpd(g_raop);
        raop_destroy(g_raop);
        g_raop = nullptr;
    }
    if (g_dnssd) {
        dnssd_destroy(g_dnssd);
        g_dnssd = nullptr;
    }
    if (env && g_frame_buf) {
        env->DeleteGlobalRef(g_frame_buf);
        g_frame_buf = nullptr;
        g_frame_buf_cap = 0;
    }
    if (env && g_audio_buf) {
        env->DeleteGlobalRef(g_audio_buf);
        g_audio_buf = nullptr;
        g_audio_buf_cap = 0;
    }
    if (g_alac_decoder) {
        delete g_alac_decoder;
        g_alac_decoder = nullptr;
    }
    g_frame_count = 0;
    g_byte_count = 0;
    g_last_stats_ms = 0;
    g_client_name.clear();
}

} // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void) reserved;
    g_jvm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_myairreceiver_receiver_AirPlayNativeBridge_nativeStart(
        JNIEnv *env,
        jobject thiz,
        jstring j_device_name,
        jstring j_device_id,
        jstring j_keyfile_path,
        jint requested_port,
        jint width,
        jint height,
        jint fps) {

    pthread_mutex_lock(&g_state_mutex);
    stop_locked(env);

    if (g_bridge_obj) {
        env->DeleteGlobalRef(g_bridge_obj);
        g_bridge_obj = nullptr;
    }
    g_bridge_obj = env->NewGlobalRef(thiz);

    jclass cls = env->GetObjectClass(thiz);
    g_mid_on_mdns_ready = env->GetMethodID(cls, "onMdnsReady", "(II[B[B)V");
    g_mid_on_state = env->GetMethodID(cls, "onStateChanged", "(Ljava/lang/String;Ljava/lang/String;)V");
    g_mid_on_video_config = env->GetMethodID(cls, "onVideoConfig", "(ZII)V");
    g_mid_on_video_frame = env->GetMethodID(cls, "onVideoFrame", "([BIZJ)V");
    g_mid_on_video_reset = env->GetMethodID(cls, "onVideoReset", "()V");
    g_mid_on_stats = env->GetMethodID(cls, "onStats", "(II)V");
    g_mid_on_audio_format = env->GetMethodID(cls, "onAudioFormat", "(II)V");
    g_mid_on_audio_frame = env->GetMethodID(cls, "onAudioFrame", "(I[BIJ)V");
    g_mid_on_audio_volume = env->GetMethodID(cls, "onAudioVolume", "(F)V");
    g_mid_on_audio_flush = env->GetMethodID(cls, "onAudioFlush", "()V");
    env->DeleteLocalRef(cls);

    const char *device_name_c = env->GetStringUTFChars(j_device_name, nullptr);
    const char *device_id_c = env->GetStringUTFChars(j_device_id, nullptr);
    const char *keyfile_c = env->GetStringUTFChars(j_keyfile_path, nullptr);

    std::string device_name = device_name_c ? device_name_c : "MyAirReceiver TV";
    std::string device_id = device_id_c ? device_id_c : "AA:BB:CC:DD:EE:FF";
    std::string keyfile = keyfile_c ? keyfile_c : "";

    if (device_name_c) env->ReleaseStringUTFChars(j_device_name, device_name_c);
    if (device_id_c) env->ReleaseStringUTFChars(j_device_id, device_id_c);
    if (keyfile_c) env->ReleaseStringUTFChars(j_keyfile_path, keyfile_c);

    raop_callbacks_t cbs;
    memset(&cbs, 0, sizeof(cbs));
    cbs.cls = nullptr;
    cbs.conn_init = cb_conn_init;
    cbs.conn_destroy = cb_conn_destroy;
    cbs.conn_feedback = cb_conn_feedback;
    cbs.conn_reset = cb_conn_reset;
    cbs.report_client_request = cb_report_client_request;
    cbs.video_set_codec_and_size = cb_video_set_codec_and_size;
    cbs.video_process = cb_video_process;
    cbs.video_pause = cb_video_pause;
    cbs.video_resume = cb_video_resume;
    cbs.video_flush = cb_video_flush;
    cbs.video_reset = cb_video_reset;
    cbs.audio_process = cb_audio_process;
    cbs.audio_flush = cb_audio_flush;
    cbs.audio_set_volume = cb_audio_set_volume;
    cbs.audio_set_metadata = cb_audio_set_metadata;
    cbs.audio_set_coverart = cb_audio_set_coverart;
    cbs.audio_stop_coverart_rendering = cb_audio_stop_coverart_rendering;
    cbs.audio_remote_control_id = cb_audio_remote_control_id;
    cbs.audio_set_progress = cb_audio_set_progress;
    cbs.audio_get_format = cb_audio_get_format;
    cbs.audio_set_client_volume = cb_audio_set_client_volume;
    cbs.mirror_video_running = cb_mirror_video_running;

    g_raop = raop_init(&cbs);
    if (!g_raop) {
        LOGE("raop_init failed");
        pthread_mutex_unlock(&g_state_mutex);
        return -1;
    }

    raop_set_log_callback(g_raop, cb_log, nullptr);
    raop_set_log_level(g_raop, LOGGER_INFO);

    if (raop_init2(g_raop, /*nohold=*/1, device_id.c_str(), keyfile.c_str()) != 0) {
        LOGE("raop_init2 failed");
        stop_locked(env);
        pthread_mutex_unlock(&g_state_mutex);
        return -2;
    }

    // Configure advertised display capability from user/auto display settings
    raop_set_plist(g_raop, "width", width > 0 ? width : 1280);
    raop_set_plist(g_raop, "height", height > 0 ? height : 720);
    raop_set_plist(g_raop, "refreshRate", fps > 0 ? fps : 60);
    raop_set_plist(g_raop, "maxFPS", fps > 0 ? fps : 60);
    raop_set_plist(g_raop, "overscanned", 0);
    // Avoid spamming multi-line clientFPSdata XML plists to logd every second on low-RAM TVs
    raop_set_plist(g_raop, "clientFPSdata", 0);

    unsigned short tcp_ports[2] = {7100, static_cast<unsigned short>(requested_port)};
    raop_set_tcp_ports(g_raop, tcp_ports);

    unsigned short server_port = static_cast<unsigned short>(requested_port);
    if (raop_start_httpd(g_raop, &server_port) <= 0) {
        LOGE("raop_start_httpd failed on port %u", server_port);
        stop_locked(env);
        pthread_mutex_unlock(&g_state_mutex);
        return -3;
    }

    char hw_bytes[6] = {0x02, 0x11, 0x22, 0x33, 0x44, 0x55};
    parse_mac_bytes(device_id.c_str(), hw_bytes);

    int dnssd_err = 0;
    g_dnssd = dnssd_init(device_name.c_str(), static_cast<int>(device_name.size()),
                         hw_bytes, 6, /*pin_pw=*/0, &dnssd_err);
    if (!g_dnssd) {
        LOGE("dnssd_init failed: %d", dnssd_err);
        stop_locked(env);
        pthread_mutex_unlock(&g_state_mutex);
        return -4;
    }

    // Sync Ed25519 public key from raop into dnssd before building TXT records
    raop_set_dnssd(g_raop, g_dnssd);

    if (dnssd_register_raop(g_dnssd, server_port) != 0 ||
        dnssd_register_airplay(g_dnssd, server_port) != 0) {
        LOGE("dnssd_register failed");
        stop_locked(env);
        pthread_mutex_unlock(&g_state_mutex);
        return -5;
    }

    int airplay_txt_len = 0;
    int raop_txt_len = 0;
    const char *airplay_txt = dnssd_get_airplay_txt(g_dnssd, &airplay_txt_len);
    const char *raop_txt = dnssd_get_raop_txt(g_dnssd, &raop_txt_len);

    if (g_mid_on_mdns_ready && airplay_txt_len > 0 && raop_txt_len > 0) {
        jbyteArray j_airplay_txt = env->NewByteArray(airplay_txt_len);
        jbyteArray j_raop_txt = env->NewByteArray(raop_txt_len);
        env->SetByteArrayRegion(j_airplay_txt, 0, airplay_txt_len,
                                reinterpret_cast<const jbyte *>(airplay_txt));
        env->SetByteArrayRegion(j_raop_txt, 0, raop_txt_len,
                                reinterpret_cast<const jbyte *>(raop_txt));
        env->CallVoidMethod(g_bridge_obj, g_mid_on_mdns_ready,
                            static_cast<jint>(server_port),
                            static_cast<jint>(server_port),
                            j_airplay_txt,
                            j_raop_txt);
        env->DeleteLocalRef(j_airplay_txt);
        env->DeleteLocalRef(j_raop_txt);
        if (env->ExceptionCheck()) env->ExceptionClear();
    }

    LOGI("UxPlay AirPlay server started on port %u (%dx%d@%dHz)",
         server_port, width, height, fps);

    pthread_mutex_unlock(&g_state_mutex);
    return static_cast<jint>(server_port);
}

extern "C" JNIEXPORT void JNICALL
Java_com_myairreceiver_receiver_AirPlayNativeBridge_nativeStop(JNIEnv *env, jobject thiz) {
    (void) thiz;
    pthread_mutex_lock(&g_state_mutex);
    stop_locked(env);
    if (g_bridge_obj) {
        env->DeleteGlobalRef(g_bridge_obj);
        g_bridge_obj = nullptr;
    }
    pthread_mutex_unlock(&g_state_mutex);
    LOGI("UxPlay AirPlay server stopped");
}
