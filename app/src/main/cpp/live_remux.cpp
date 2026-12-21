// Live remux: RTP-over-HTTP live url -> MPEG-TS on a pipe.
//
// 直播间大量这种地址：URL 是 http://host:4000/rtp/239.x.x.x:8008，里面是 RTP 包，
// 浏览器和海阔都解不了；App 能播是因为 ijk 的 ffmpeg 有 RTP 解包器。
// 这里复用 App 内置的 mpv 版 ffmpeg（libmvformat/libmvcodec，dlopen 绑符号），
// 把同一条地址重新封装成 TS，网页端用 mpegts.js 播；只做 -c copy，不转码。

#include <android/log.h>
#include <dlfcn.h>
#include <jni.h>
#include <signal.h>
#include <unistd.h>

#include <atomic>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/mem.h>
}

#define LOG_TAG "LiveRemux"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)

namespace {

decltype(&avformat_network_init) p_network_init;
decltype(&avformat_alloc_context) p_alloc_context;
decltype(&avformat_open_input) p_open_input;
decltype(&avformat_find_stream_info) p_find_stream_info;
decltype(&avformat_close_input) p_close_input;
decltype(&av_read_frame) p_read_frame;
decltype(&avformat_alloc_output_context2) p_alloc_output;
decltype(&avformat_new_stream) p_new_stream;
decltype(&avcodec_parameters_copy) p_parameters_copy;
decltype(&avformat_write_header) p_write_header;
decltype(&av_interleaved_write_frame) p_write_frame;
decltype(&av_write_trailer) p_write_trailer;
decltype(&avformat_free_context) p_free_context;
decltype(&avio_alloc_context) p_avio_alloc;
decltype(&avio_context_free) p_avio_free;
decltype(&av_packet_alloc) p_packet_alloc;
decltype(&av_packet_free) p_packet_free;
decltype(&av_packet_unref) p_packet_unref;
decltype(&av_packet_rescale_ts) p_rescale;
decltype(&av_dict_set) p_dict_set;
decltype(&av_dict_free) p_dict_free;
decltype(&av_strerror) p_strerror;

bool gBound = false;
std::mutex gBindMutex;
void* gHandles[6];
int gHandleCount = 0;
std::mutex gErrorMutex;
std::string gLastError;

std::string jstringToUtf8(JNIEnv* env, jstring value) {
    if (value == nullptr) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars == nullptr ? "" : chars;
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return result;
}

void setError(const std::string& text) {
    std::lock_guard<std::mutex> lock(gErrorMutex);
    gLastError = text;
}

void* openLibrary(const std::string& dir, const char* name) {
    std::string path = dir + "/" + name;
    void* handle = dlopen(path.c_str(), RTLD_NOW | RTLD_GLOBAL);
    if (handle == nullptr) LOGW("dlopen %s failed: %s", path.c_str(), dlerror());
    return handle;
}

template <typename T>
bool bind(T& target, const char* name) {
    for (int i = 0; i < gHandleCount; i++) {
        target = reinterpret_cast<T>(dlsym(gHandles[i], name));
        if (target != nullptr) return true;
    }
    return false;
}

std::string errorText(int code) {
    char buffer[128];
    buffer[0] = '\0';
    if (p_strerror != nullptr && p_strerror(code, buffer, sizeof(buffer)) == 0) return std::string(buffer);
    return "code " + std::to_string(code);
}

struct Remuxer {
    AVFormatContext* in = nullptr;
    AVFormatContext* out = nullptr;
    AVIOContext* avio = nullptr;
    AVPacket* pkt = nullptr;
    unsigned char* ioBuffer = nullptr;
    /** 输入流下标 → 输出流下标，-1 表示这条流不转（数据流等）。 */
    std::vector<int> map;
    int fd = -1;
    std::atomic<bool> stop{false};
    std::thread worker;
};

int writePacket(void* opaque, const uint8_t* data, int size) {
    Remuxer* self = static_cast<Remuxer*>(opaque);
    int written = 0;
    while (written < size) {
        ssize_t n = ::write(self->fd, data + written, (size_t) (size - written));
        if (n <= 0) return -1;  // 浏览器断开，让 ffmpeg 写失败后线程退出
        written += (int) n;
    }
    return size;
}

void runRemux(Remuxer* self) {
    while (!self->stop.load(std::memory_order_relaxed)) {
        int read = p_read_frame(self->in, self->pkt);
        if (read < 0) break;
        int index = self->pkt->stream_index;
        if (index >= 0 && index < (int) self->in->nb_streams) {
            AVStream* src = self->in->streams[index];
            int outIndex = index < (int) self->map.size() ? self->map[index] : -1;
            if (outIndex >= 0) {
                AVStream* dst = self->out->streams[outIndex];
                p_rescale(self->pkt, src->time_base, dst->time_base);
                self->pkt->stream_index = outIndex;
                self->pkt->pos = -1;
                int write = p_write_frame(self->out, self->pkt);
                if (write < 0) {
                    LOGW("write frame failed: %s", errorText(write).c_str());
                    p_packet_unref(self->pkt);
                    break;
                }
            }
        }
        p_packet_unref(self->pkt);
    }
    if (self->out != nullptr) p_write_trailer(self->out);
    LOGI("remux end");
}

void release(Remuxer* self) {
    if (self == nullptr) return;
    self->stop.store(true, std::memory_order_relaxed);
    if (self->worker.joinable()) self->worker.join();
    if (self->out != nullptr) {
        p_free_context(self->out);
        self->out = nullptr;
    }
    if (self->avio != nullptr) {
        // CUSTOM_IO 模式下 avio 和它自己的缓冲区由调用方释放，ffmpeg 不会动。
        AVIOContext* avio = self->avio;
        avio->buffer = nullptr;
        p_avio_free(&avio);
        self->avio = nullptr;
    }
    if (self->ioBuffer != nullptr) {
        std::free(self->ioBuffer);
        self->ioBuffer = nullptr;
    }
    if (self->in != nullptr) p_close_input(&self->in);
    if (self->pkt != nullptr) p_packet_free(&self->pkt);
    if (self->fd >= 0) close(self->fd);
    delete self;
}

bool bindAll() {
    if (gHandleCount == 0) return false;
    bool ok = true;
    ok &= bind(p_network_init, "avformat_network_init");
    ok &= bind(p_alloc_context, "avformat_alloc_context");
    ok &= bind(p_open_input, "avformat_open_input");
    ok &= bind(p_find_stream_info, "avformat_find_stream_info");
    ok &= bind(p_close_input, "avformat_close_input");
    ok &= bind(p_read_frame, "av_read_frame");
    ok &= bind(p_alloc_output, "avformat_alloc_output_context2");
    ok &= bind(p_new_stream, "avformat_new_stream");
    ok &= bind(p_parameters_copy, "avcodec_parameters_copy");
    ok &= bind(p_write_header, "avformat_write_header");
    ok &= bind(p_write_frame, "av_interleaved_write_frame");
    ok &= bind(p_write_trailer, "av_write_trailer");
    ok &= bind(p_free_context, "avformat_free_context");
    ok &= bind(p_avio_alloc, "avio_alloc_context");
    ok &= bind(p_avio_free, "avio_context_free");
    ok &= bind(p_packet_alloc, "av_packet_alloc");
    ok &= bind(p_packet_free, "av_packet_free");
    ok &= bind(p_packet_unref, "av_packet_unref");
    ok &= bind(p_rescale, "av_packet_rescale_ts");
    ok &= bind(p_dict_set, "av_dict_set");
    ok &= bind(p_dict_free, "av_dict_free");
    ok &= bind(p_strerror, "av_strerror");
    if (!ok) LOGW("some ffmpeg symbols missing");
    return ok;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_fongmi_android_tv_server_webplayer_LiveRemuxNative_nativeSetup(JNIEnv* env, jclass, jstring libDir) {
    std::lock_guard<std::mutex> lock(gBindMutex);
    if (gBound) return JNI_TRUE;
    std::string dir = jstringToUtf8(env, libDir);
    if (dir.empty()) return JNI_FALSE;
    const char* libraries[] = {"libc++_shared.so", "libmvutil.so", "libmwresample.so",
                               "libmwscale.so", "libmvcodec.so", "libmvformat.so"};
    for (const char* library : libraries) {
        void* handle = openLibrary(dir, library);
        if (handle == nullptr) return JNI_FALSE;
        if (gHandleCount < 6) gHandles[gHandleCount++] = handle;
    }
    if (!bindAll()) return JNI_FALSE;
    // 浏览器中断时写管道会触发 SIGPIPE，默认动作是杀进程，必须忽略。
    signal(SIGPIPE, SIG_IGN);
    p_network_init();
    gBound = true;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_fongmi_android_tv_server_webplayer_LiveRemuxNative_nativeStart(JNIEnv* env, jclass, jstring url,
                                                                      jint fd, jobjectArray headers) {
    if (!gBound) return 0;
    std::string target = jstringToUtf8(env, url);
    if (target.empty() || fd < 0) return 0;
    setError("");

    Remuxer* self = new Remuxer();
    self->fd = fd;
    self->in = p_alloc_context();
    if (self->in == nullptr) {
        release(self);
        return 0;
    }
    AVDictionary* options = nullptr;
    p_dict_set(&options, "timeout", "15000000", 0);
    p_dict_set(&options, "probesize", "2000000", 0);
    p_dict_set(&options, "analyzeduration", "3000000", 0);
    // 直播地址常常是 http 包 RTP：让 ffmpeg 按内容自己选解复用器，别预设格式。
    if (headers != nullptr) {
        int count = env->GetArrayLength(headers);
        for (int i = 0; i < count; i++) {
            jstring item = (jstring) env->GetObjectArrayElement(headers, i);
            std::string pair = jstringToUtf8(env, item);
            env->DeleteLocalRef(item);
            int colon = (int) pair.find(':');
            if (colon > 0) {
                std::string name = pair.substr(0, colon);
                std::string value = pair.substr(colon + 1);
                while (!value.empty() && value.front() == ' ') value.erase(value.begin());
                p_dict_set(&options, name.c_str(), value.c_str(), 0);
            }
        }
    }
    int openResult = p_open_input(&self->in, target.c_str(), nullptr, &options);
    p_dict_free(&options);
    if (openResult < 0) {
        LOGW("open failed %d %s %s", openResult, errorText(openResult).c_str(), target.c_str());
        setError("打不开直播源：" + errorText(openResult));
        release(self);
        return 0;
    }
    if (p_find_stream_info(self->in, nullptr) < 0) {
        LOGW("find_stream_info failed (continue)");
    }
    if (p_alloc_output(&self->out, nullptr, "mpegts", nullptr) < 0 || self->out == nullptr) {
        setError("创建 TS 输出失败");
        release(self);
        return 0;
    }
    self->map.assign(self->in->nb_streams, -1);
    for (int i = 0; i < (int) self->in->nb_streams; i++) {
        AVStream* src = self->in->streams[i];
        AVMediaType type = src->codecpar->codec_type;
        if (type != AVMEDIA_TYPE_VIDEO && type != AVMEDIA_TYPE_AUDIO) continue;
        AVStream* dst = p_new_stream(self->out, nullptr);
        if (dst == nullptr) continue;
        if (p_parameters_copy(dst->codecpar, src->codecpar) < 0) continue;
        dst->time_base = src->time_base;
        self->map[i] = dst->index;
    }
    self->ioBuffer = (unsigned char*) std::malloc(65536);
    if (self->ioBuffer == nullptr) {
        setError("分配输出缓冲失败");
        release(self);
        return 0;
    }
    // avio_alloc_context(buffer, size, write_flag, opaque, read, write, seek)
    self->avio = p_avio_alloc(self->ioBuffer, 65536, 1, self, nullptr, writePacket, nullptr);
    if (self->avio == nullptr) {
        setError("创建输出 IO 失败");
        release(self);
        return 0;
    }
    self->avio->seekable = 0;
    self->out->pb = self->avio;
    self->out->flags |= AVFMT_FLAG_CUSTOM_IO;
    if (p_write_header(self->out, nullptr) < 0) {
        setError("写 TS 头失败");
        release(self);
        return 0;
    }
    self->pkt = p_packet_alloc();
    if (self->pkt == nullptr) {
        setError("分配 packet 失败");
        release(self);
        return 0;
    }
    LOGI("remux start %s", target.c_str());
    self->worker = std::thread(runRemux, self);
    return reinterpret_cast<jlong>(self);
}

extern "C" JNIEXPORT void JNICALL
Java_com_fongmi_android_tv_server_webplayer_LiveRemuxNative_nativeStop(JNIEnv*, jclass, jlong handle) {
    release(reinterpret_cast<Remuxer*>(handle));
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_fongmi_android_tv_server_webplayer_LiveRemuxNative_nativeLastError(JNIEnv* env, jclass) {
    std::lock_guard<std::mutex> lock(gErrorMutex);
    return env->NewStringUTF(gLastError.c_str());
}
