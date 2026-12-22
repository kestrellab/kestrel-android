// Kestrel Lab for Android: the libretro host. One game at a time, on its own thread: it runs the core, draws its
// picture with OpenGL ES and plays its sound through AAudio. Everything that touches the core happens on that thread;
// other threads hand it work with Host::call.
#include <string_view>
#include <jni.h>
#include <dlfcn.h>
#include <sys/resource.h>
#include <unistd.h>
#include <aaudio/AAudio.h>
#include <android/log.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdarg>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <deque>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <utility>
#include <vector>
#include "effects.h"
#include "kestrel_ra.h"

static std::atomic<int> shaderProblems{0};
// Acceleration in g and turning in radians a second, on the console's axes, for each player; a device lying still reads
// gravity alone. Player 1's is the 3DS's, or this device's or a phone's Wii Remote; the others' are phones' Remotes.
static std::atomic<float> motion[4][6] = {{0.0f, 0.0f, -1.0f, 0.0f, 0.0f, 0.0f}, {0.0f, 0.0f, -1.0f, 0.0f, 0.0f, 0.0f},
                                          {0.0f, 0.0f, -1.0f, 0.0f, 0.0f, 0.0f}, {0.0f, 0.0f, -1.0f, 0.0f, 0.0f, 0.0f}};
// The Wii: which players' Remotes move by sensors (bit n is port n, WiiMotion.kt). Dolphin asks as a port's controller is
// set; the others tilt with a stick, as before. How often it read them, and each port's controller, for the self-test.
static std::atomic<unsigned> moving{0};
static std::atomic<unsigned> sensorReads{0};
static std::atomic<unsigned> devices[4] = {0, 0, 0, 0};
// RetroAchievements: the console the next game is for (0: none), and how a sign-in or a game's load ended (Achievements.kt).
static std::atomic<unsigned> raConsole{0};
static void raSay(const char *kind, int result, const char *message);
#include "libretro.h"

// ---- The log the player can share (emulation/AppLog.kt) -----------------------------------------------------------
// The emulator's own lines and the host's, in a file mapped into memory: a line costs a format and a copy under a lock,
// with no system call, and what is written survives the app crashing, since the file's pages belong to Android. The file
// is a ring: a 64-byte header (the magic, then how many bytes were ever written, little-endian) and 1 MB of lines, each
// "<milliseconds since 1970> <source>: <text>". Kotlin unrolls it when the log is shared.
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
namespace ring {
constexpr size_t HEADER = 64, SIZE = 1 << 20;
constexpr char MAGIC[8] = {'K', 'L', 'R', 'I', 'N', 'G', '1', 0};
std::mutex lock;
char *map = nullptr;

void open(const char *path) {
    std::lock_guard<std::mutex> hold(lock);
    if (map) return;
    const int file = ::open(path, O_RDWR | O_CREAT | O_CLOEXEC, 0600);
    if (file < 0) return;
    struct stat about{};
    const bool fresh = fstat(file, &about) != 0 || size_t(about.st_size) != HEADER + SIZE;
    if (fresh && ftruncate(file, off_t(HEADER + SIZE)) != 0) { ::close(file); return; }
    void *at = mmap(nullptr, HEADER + SIZE, PROT_READ | PROT_WRITE, MAP_SHARED, file, 0);
    ::close(file);
    if (at == MAP_FAILED) return;
    map = static_cast<char *>(at);
    if (fresh || memcmp(map, MAGIC, sizeof MAGIC) != 0) {
        memset(map, 0, HEADER);
        memcpy(map, MAGIC, sizeof MAGIC);
    }
}

// One line; `source` is "core I", "core W", "host" and so on. Never blocks on anything but the other writers.
void vline(const char *source, const char *format, va_list list) {
    if (!map) return;
    char text[1024];
    timespec t{};
    clock_gettime(CLOCK_REALTIME, &t);
    int n = snprintf(text, sizeof text, "%lld %s: ", (long long) t.tv_sec * 1000 + t.tv_nsec / 1000000, source);
    if (n < 0 || size_t(n) >= sizeof text) return;
    const int body = vsnprintf(text + n, sizeof text - size_t(n), format, list);
    if (body < 0) return;
    size_t length = std::min(sizeof text - 1, size_t(n) + size_t(body));
    while (length > size_t(n) && (text[length - 1] == '\n' || text[length - 1] == '\r')) length--;
    for (size_t i = size_t(n); i < length; i++) if (text[i] == '\n' || text[i] == '\r') text[i] = ' ';
    text[length++] = '\n';
    std::lock_guard<std::mutex> hold(lock);
    uint64_t head;
    memcpy(&head, map + 8, sizeof head);
    const size_t at = size_t(head % SIZE), first = std::min(length, SIZE - at);
    memcpy(map + HEADER + at, text, first);
    if (first < length) memcpy(map + HEADER, text + first, length - first);
    head += length;
    memcpy(map + 8, &head, sizeof head);
}

void line(const char *source, const char *format, ...) {
    va_list list;
    va_start(list, format);
    vline(source, format, list);
    va_end(list);
}
} // namespace ring

static void hostLog(const char *format, ...) {
    va_list list;
    va_start(list, format);
    __android_log_vprint(ANDROID_LOG_INFO, "kestrel", format, list);
    va_end(list);
    va_start(list, format);
    ring::vline("host", format, list);
    va_end(list);
}
#define LOG(...) hostLog(__VA_ARGS__)

namespace {

double now() {
    timespec t{};
    clock_gettime(CLOCK_MONOTONIC, &t);
    return double(t.tv_sec) + double(t.tv_nsec) * 1e-9;
}

// ---- Sound -----------------------------------------------------------------------------------------------------

// The core's sound, resampled to the device's rate and queued for AAudio's own thread. The rate is nudged by up to
// half a percent so the queue stays near its target: the picture keeps the console's speed and the sound never
// runs dry or piles up.
class Sound {
public:
    void open(double coreRate) {
        close();
        sourceRate = coreRate > 1000 ? coreRate : 48000;
        AAudioStreamBuilder *builder = nullptr;
        if (AAudio_createStreamBuilder(&builder) != AAUDIO_OK) return;
        AAudioStreamBuilder_setPerformanceMode(builder, AAUDIO_PERFORMANCE_MODE_LOW_LATENCY);
        AAudioStreamBuilder_setUsage(builder, AAUDIO_USAGE_GAME);
        AAudioStreamBuilder_setFormat(builder, AAUDIO_FORMAT_PCM_I16);
        AAudioStreamBuilder_setChannelCount(builder, 2);
        AAudioStreamBuilder_setDataCallback(builder, [](AAudioStream *, void *self, void *out, int32_t frames) {
            static_cast<Sound *>(self)->fill(static_cast<int16_t *>(out), frames);
            return aaudio_data_callback_result_t(AAUDIO_CALLBACK_RESULT_CONTINUE);
        }, this);
        // Headphones unplugged, Bluetooth connected: the stream is gone, and the game's thread opens a new one.
        AAudioStreamBuilder_setErrorCallback(builder, [](AAudioStream *, void *self, aaudio_result_t) {
            static_cast<Sound *>(self)->lost = true;
        }, this);
        lost = false;
        if (AAudioStreamBuilder_openStream(builder, &stream) == AAUDIO_OK) {
            const int burst = AAudioStream_getFramesPerBurst(stream);
            outRate = AAudioStream_getSampleRate(stream);
            AAudioStream_setBufferSizeInFrames(stream, burst * 2);
            shortest = burst;
            aim();
            head = 0;
            tail = 0;
            AAudioStream_requestStart(stream);
        } else {
            stream = nullptr;
        }
        AAudioStreamBuilder_delete(builder);
    }

    void close() {
        if (stream) {
            AAudioStream_requestStop(stream);
            AAudioStream_close(stream);
            stream = nullptr;
        }
        position = 0;
        memset(history, 0, sizeof history);
    }

    // How much sound to keep ready, in milliseconds: less answers sooner, more rides out hiccups. 0 is automatic.
    void latency(int milliseconds) {
        wanted = milliseconds;
        aim();
    }

    void recover() {
        if (lost.exchange(false)) open(sourceRate);
    }

    void push(const int16_t *data, size_t frames) {
        if (!stream || muted) return;
        const int target = this->target.load(std::memory_order_relaxed);
        const int queued = int(head.load(std::memory_order_relaxed) - tail.load(std::memory_order_acquire));
        const double nudge = std::clamp(double(queued - target) / target, -1.0, 1.0) * 0.005;
        const double step = sourceRate / outRate * (1.0 + nudge);
        uint64_t write = head.load(std::memory_order_relaxed);
        const uint64_t limit = tail.load(std::memory_order_acquire) + capacity;
        const bool tapOn = tapping.load(std::memory_order_relaxed);
        for (size_t i = 0; i < frames; i++) {
            for (int c = 0; c < 2; c++) {
                history[0][c] = history[1][c];
                history[1][c] = history[2][c];
                history[2][c] = history[3][c];
                history[3][c] = data[i * 2 + c];
            }
            // Cubic (Hermite) between the two middle samples.
            while (position < 1.0) {
                if (write < limit || tapOn) {
                    const float t = float(position);
                    int16_t made[2];
                    for (int c = 0; c < 2; c++) {
                        const float a = history[0][c], b = history[1][c], d = history[2][c], e = history[3][c];
                        const float m0 = (d - a) * 0.5f, m1 = (e - b) * 0.5f;
                        const float v = b + t * (m0 + t * ((3 * (d - b) - 2 * m0 - m1) + t * (2 * (b - d) + m0 + m1)));
                        made[c] = int16_t(std::clamp(v, -32768.0f, 32767.0f));
                    }
                    if (write < limit) {
                        ring[(write % capacity) * 2] = made[0];
                        ring[(write % capacity) * 2 + 1] = made[1];
                        write++;
                    }
                    if (tapOn) keep(made);
                }
                position += step;
            }
            position -= 1.0;
        }
        head.store(write, std::memory_order_release);
    }

    std::atomic<float> volume{1.0f};
    std::atomic<bool> silent{false};
    bool muted = false; // the frames run-ahead plays out of sight; the game's thread only
    std::atomic<int> peak{0}; // loudest sample so far, for the self-test

    // The replay's copy of what is heard (emulation/Replay.kt), at the device's rate: only while one is kept.
    std::atomic<bool> tapping{false};
    int rate() const { return outRate; }
    // Up to `frames` of it into `out`, oldest first; how many. From the replay's thread.
    size_t take(int16_t *out, size_t frames) {
        const uint64_t read = tapTail.load(std::memory_order_relaxed);
        const size_t count = size_t(std::min<uint64_t>(frames, tapHead.load(std::memory_order_acquire) - read));
        for (size_t i = 0; i < count; i++) {
            out[i * 2] = tap[((read + i) % tapCapacity) * 2];
            out[i * 2 + 1] = tap[((read + i) % tapCapacity) * 2 + 1];
        }
        tapTail.store(read + count, std::memory_order_release);
        return count;
    }

private:
    static constexpr uint64_t tapCapacity = 65536;
    std::vector<int16_t> tap = std::vector<int16_t>(tapCapacity * 2);
    std::atomic<uint64_t> tapHead{0}, tapTail{0};
    // The game's thread: a full copy (the replay stopped reading) loses the newest, not what is being read.
    void keep(const int16_t made[2]) {
        const uint64_t at = tapHead.load(std::memory_order_relaxed);
        if (at - tapTail.load(std::memory_order_acquire) >= tapCapacity) return;
        tap[(at % tapCapacity) * 2] = made[0];
        tap[(at % tapCapacity) * 2 + 1] = made[1];
        tapHead.store(at + 1, std::memory_order_release);
    }

    static constexpr uint64_t capacity = 16384;

    void aim() {
        target = std::min<int>(int(capacity) / 2, std::max<int>(outRate * (wanted ? wanted : 45) / 1000, shortest * (wanted ? 2 : 3)));
        patient = wanted != 0;
    }

    void fill(int16_t *out, int32_t frames) {
        uint64_t read = tail.load(std::memory_order_relaxed);
        const uint64_t available = head.load(std::memory_order_acquire) - read;
        // With a delay of the player's choosing, an empty queue fills up to it again before anything is heard.
        if (!patient.load(std::memory_order_relaxed)) filling = false;
        else if (available == 0) filling = true;
        else if (available >= uint64_t(target.load(std::memory_order_relaxed))) filling = false;
        const bool play = !silent.load(std::memory_order_relaxed) && !filling;
        const float loud = volume.load(std::memory_order_relaxed);
        int loudest = peak.load(std::memory_order_relaxed);
        for (int32_t i = 0; i < frames; i++) {
            // A short fade on pause, resume and gaps, so none of them clicks.
            const bool has = play && uint64_t(i) < available;
            gain += ((has ? loud : 0.0f) - gain) * 0.02f;
            if (has) {
                last[0] = ring[(read % capacity) * 2];
                last[1] = ring[(read % capacity) * 2 + 1];
                read++;
            }
            out[i * 2] = int16_t(last[0] * gain);
            out[i * 2 + 1] = int16_t(last[1] * gain);
            loudest = std::max(loudest, std::abs(int(out[i * 2])));
        }
        peak.store(loudest, std::memory_order_relaxed);
        tail.store(read, std::memory_order_release);
    }

    AAudioStream *stream = nullptr;
    std::atomic<bool> lost{false};
    double sourceRate = 48000, position = 0;
    int outRate = 48000, shortest = 192, wanted = 0;
    std::atomic<int> target{2160};
    std::atomic<bool> patient{false};
    bool filling = false; // AAudio's thread only
    float history[4][2]{}, gain = 0, last[2]{};
    std::vector<int16_t> ring = std::vector<int16_t>(capacity * 2);
    std::atomic<uint64_t> head{0}, tail{0};
};

// ---- Picture ---------------------------------------------------------------------------------------------------

struct Frame {
    std::vector<uint8_t> pixels;
    unsigned width = 0, height = 0;
    bool wide = false; // 4 bytes a pixel (XRGB8888), else 2 (RGB565)
    bool drawn3d = false; // the core drew it itself, and it is in Picture's target, not in `pixels`
};

class Picture {
public:
    void attach(ANativeWindow *next) {
        detach();
        window = next;
        if (!window) return;
        prepare();
        surface = eglCreateWindowSurface(display, config, window, nullptr);
        if (!eglMakeCurrent(display, surface, surface, context)) {
            LOG("eglMakeCurrent failed %x", eglGetError());
            rest();
            return;
        }
        // The game's own clock sets the pace; the compositor shows the newest frame at each refresh, without tearing.
        eglSwapInterval(display, 0);
        if (!program) build();
        fresh = true;
        glowFresh = true;
        rest();
    }

    // For cores that draw with the graphics chip: a context of their own, so nothing they set reaches our drawing, and
    // a picture to draw into that ours can read. It stays current on the game's thread between our own drawing.
    bool offer(int major, int minor) {
        prepare();
        for (const auto &v : {std::pair<int, int>{3, 2}, {3, 1}, {3, 0}}) {
            if (v < std::pair<int, int>{major, minor}) break;
            const EGLint version[] = {EGL_CONTEXT_MAJOR_VERSION, v.first, EGL_CONTEXT_MINOR_VERSION, v.second, EGL_NONE};
            coreContext = eglCreateContext(display, config, context, version);
            if (coreContext != EGL_NO_CONTEXT) break;
        }
        if (coreContext == EGL_NO_CONTEXT) return false;
        const EGLint tiny[] = {EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE};
        corner = eglCreatePbufferSurface(display, config, tiny);
        return eglMakeCurrent(display, corner, corner, coreContext);
    }

    void makeTarget(unsigned width, unsigned height) {
        if (target && width <= targetWidth && height <= targetHeight) return;
        GLint most = 4096;
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &most);
        targetWidth = std::clamp(width, 16u, unsigned(most));
        targetHeight = std::clamp(height, 16u, unsigned(most));
        if (!target) {
            glGenFramebuffers(1, &target);
            glGenTextures(1, &targetColour);
            glGenRenderbuffers(1, &targetDepth);
        }
        glBindTexture(GL_TEXTURE_2D, targetColour);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, targetWidth, targetHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
        for (const GLenum side : {GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T}) glTexParameteri(GL_TEXTURE_2D, side, GL_CLAMP_TO_EDGE);
        for (const GLenum size : {GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER}) glTexParameteri(GL_TEXTURE_2D, size, GL_LINEAR);
        glBindTexture(GL_TEXTURE_2D, 0);
        glBindRenderbuffer(GL_RENDERBUFFER, targetDepth);
        glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH24_STENCIL8, targetWidth, targetHeight);
        glBindRenderbuffer(GL_RENDERBUFFER, 0);
        glBindFramebuffer(GL_FRAMEBUFFER, target);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, targetColour, 0);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, targetDepth);
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) LOG("the 3D picture is incomplete");
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT | GL_STENCIL_BUFFER_BIT);
    }

    // What the core drew, as pixels in the order a software core gives them: for save pictures.
    Frame read(const Frame &from) {
        Frame out;
        out.width = std::min(from.width, targetWidth);
        out.height = std::min(from.height, targetHeight);
        out.wide = true;
        const size_t row = size_t(out.width) * 4;
        std::vector<uint8_t> raw(row * out.height);
        // The core's own context: what it has set is put back.
        GLint was = 0, buffer = 0, length = 0;
        glGetIntegerv(GL_READ_FRAMEBUFFER_BINDING, &was);
        glGetIntegerv(GL_PIXEL_PACK_BUFFER_BINDING, &buffer);
        glGetIntegerv(GL_PACK_ROW_LENGTH, &length);
        glBindBuffer(GL_PIXEL_PACK_BUFFER, 0);
        glPixelStorei(GL_PACK_ROW_LENGTH, 0);
        glBindFramebuffer(GL_READ_FRAMEBUFFER, target);
        glPixelStorei(GL_PACK_ALIGNMENT, 4);
        glReadPixels(0, 0, out.width, out.height, GL_RGBA, GL_UNSIGNED_BYTE, raw.data());
        glBindFramebuffer(GL_READ_FRAMEBUFFER, GLuint(was));
        glBindBuffer(GL_PIXEL_PACK_BUFFER, GLuint(buffer));
        glPixelStorei(GL_PACK_ROW_LENGTH, length);
        out.pixels.resize(raw.size());
        for (unsigned y = 0; y < out.height; y++) {
            const uint8_t *a = raw.data() + row * (upward ? out.height - 1 - y : y);
            uint8_t *b = out.pixels.data() + row * y;
            for (unsigned x = 0; x < out.width; x++, a += 4, b += 4) { b[0] = a[2]; b[1] = a[1]; b[2] = a[0]; b[3] = 255; }
        }
        return out;
    }

    void detach() {
        if (surface != EGL_NO_SURFACE) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            eglDestroySurface(display, surface);
            surface = EGL_NO_SURFACE;
            rest();
        }
        if (window) {
            ANativeWindow_release(window);
            window = nullptr;
        }
    }

    void close() {
        stopRecording();
        detach();
        if (coreContext != EGL_NO_CONTEXT) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            eglDestroyContext(display, coreContext);
            coreContext = EGL_NO_CONTEXT;
        }
        if (corner != EGL_NO_SURFACE) {
            eglDestroySurface(display, corner);
            corner = EGL_NO_SURFACE;
        }
        target = targetColour = targetDepth = targetWidth = targetHeight = 0;
        if (context != EGL_NO_CONTEXT) {
            eglDestroyContext(display, context);
            context = EGL_NO_CONTEXT;
        }
        display = EGL_NO_DISPLAY;
        program = texture = before = 0;
        beforeWidth = beforeHeight = 0;
        glowTarget = glowColour = glowDown = glowUp = glowShown = glowShownTarget = glowShow = 0;
        for (Look &look : looks) look = {};
    }

    // Tells a 90, 120 or 144 Hz screen the game's rate, so it can pick a refresh that shows every frame equally long.
    // The call is newer than the oldest Android we support, so it is looked up.
    void rate(double fps) {
        using SetRate = int32_t (*)(ANativeWindow *, float, int8_t);
        static const auto set = reinterpret_cast<SetRate>(dlsym(RTLD_DEFAULT, "ANativeWindow_setFrameRate"));
        if (window && set) set(window, float(fps), 1 /* fixed source */);
    }

    void draw(const Frame &frame, double aspect, bool changed) {
        if (surface == EGL_NO_SURFACE) return;
        if (coreContext != EGL_NO_CONTEXT) {
            glFlush();
            eglMakeCurrent(display, surface, surface, context);
        }
        const int sw = ANativeWindow_getWidth(window), sh = ANativeWindow_getHeight(window);
        // The screen is cleared only once the glow's small pictures are made: drawing elsewhere in between would make a
        // tiled graphics chip write the screen out and read it back.
        const auto clear = [sw, sh] {
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glViewport(0, 0, sw, sh);
            glClearColor(0, 0, 0, 1);
            glClear(GL_COLOR_BUFFER_BIT);
        };
        if (!frame.width || !frame.height) clear();
        if (frame.width && frame.height) {
            // The soft LCD blends in the frame before: each new frame goes in the other texture.
            const bool trail = effect == 5 && !frame.drawn3d;
            if (trail && changed && !fresh) {
                if (!before) {
                    glGenTextures(1, &before);
                    glBindTexture(GL_TEXTURE_2D, before);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
                    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
                }
                std::swap(texture, before);
                std::swap(texWidth, beforeWidth);
                std::swap(texHeight, beforeHeight);
                std::swap(texWide, beforeWide);
            }
            glBindTexture(GL_TEXTURE_2D, frame.drawn3d ? targetColour : texture);
            if (!frame.drawn3d && (changed || fresh)) {
                glPixelStorei(GL_UNPACK_ALIGNMENT, frame.wide ? 4 : 2);
                const GLenum inner = frame.wide ? GL_RGBA8 : GL_RGB565, format = frame.wide ? GL_RGBA : GL_RGB;
                const GLenum type = frame.wide ? GL_UNSIGNED_BYTE : GL_UNSIGNED_SHORT_5_6_5;
                if (fresh || texWidth != frame.width || texHeight != frame.height || texWide != frame.wide) {
                    glTexImage2D(GL_TEXTURE_2D, 0, inner, frame.width, frame.height, 0, format, type, frame.pixels.data());
                    texWidth = frame.width;
                    texHeight = frame.height;
                    texWide = frame.wide;
                } else {
                    glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, frame.width, frame.height, format, type, frame.pixels.data());
                }
                fresh = false;
            }
            const GLuint shown = frame.drawn3d ? targetColour : texture;
            int l = left, t = top, w = right - left, h = bottom - top;
            if (w <= 0 || h <= 0) { l = t = 0; w = sw; h = sh; }
            // The whole picture at its own shape or the player's, centred in the space the app leaves it; or the space
            // filled, with the picture's edges cut off or its shape pulled.
            if (turn & 1) aspect = 1.0 / aspect;
            if (shape > 0) aspect = shape;
            int pw = w, ph = int(std::lround(w / aspect));
            if (shape < 0) ph = h;
            else if (cover ? ph < h : ph > h) { ph = h; pw = int(std::lround(h * aspect)); }
            // Moved and zoomed by the player (Adjust picture): then it may reach past its space, over the whole screen.
            const bool adjusted = zoom != 1.0f || dx != 0.0f || dy != 0.0f;
            if (adjusted) {
                pw = std::max(1, int(std::lround(pw * zoom)));
                ph = std::max(1, int(std::lround(ph * zoom)));
            }
            const int px = l + (w - pw) / 2 + int(std::lround(dx * w)), py = t + (h - ph) / 2 + int(std::lround(dy * h));
            // The game's own colours, blurred and dimmed, in the space the picture leaves.
            // Only in the picture's own space: around it are a skin's housing or the touch buttons, over which no glow
            // would show or be wanted.
            const bool glowing = glow && pieceCount == 0 && (px > l || py > t || px + pw < l + w || py + ph < t + h);
            if (glowing) makeGlow(frame, shown, changed);
            clear();
            if (glowing) {
                showGlow(sw, sh, l, t, w, h, px, py, pw, ph);
                glBindTexture(GL_TEXTURE_2D, shown);
            }
            // Where it goes: the whole picture once, or pieces of it in places of their own (an imported skin's two DS
            // screens). A piece is drawn as the whole picture made so large that the piece lands on its place, cut to it.
            struct Place { int x, y, w, h, cutX, cutY, cutW, cutH; };
            Place places[2];
            int count = 0;
            for (int i = 0; i < pieceCount && i < 2; i++) {
                const float *piece = pieces + i * 8;
                if (piece[2] <= 0 || piece[3] <= 0 || piece[6] <= 0 || piece[7] <= 0) continue;
                const int vw = int(std::lround(piece[6] / piece[2])), vh = int(std::lround(piece[7] / piece[3]));
                places[count++] = {int(std::lround(piece[4] - piece[0] * vw)), int(std::lround(piece[5] - piece[1] * vh)), vw, vh,
                                   int(piece[4]), int(piece[5]), int(piece[6]), int(piece[7])};
            }
            if (count == 0) places[count++] = adjusted ? Place{px, py, pw, ph, 0, 0, sw, sh} : Place{px, py, pw, ph, l, t, w, h};
            // A finger is read on the last: the touch screen.
            placed[0] = places[count - 1].x;
            placed[1] = places[count - 1].y;
            placed[2] = places[count - 1].w;
            placed[3] = places[count - 1].h;
            for (int i = 0; i < count; i++) {
                const Place &at = places[i];
                const int vw = at.w, vh = at.h;
                glViewport(at.x, sh - at.y - vh, vw, vh);
                glScissor(at.cutX, sh - at.cutY - at.cutH, at.cutW, at.cutH);
                glEnable(GL_SCISSOR_TEST);
                paint(frame, vw, vh, trail);
            }
            glDisable(GL_SCISSOR_TEST);
        }
        eglSwapBuffers(display, surface);
        if (recSurface != EGL_NO_SURFACE) recordFrame(frame, aspect); // the shape it was shown at
        rest();
    }

    // ---- The replay (emulation/Replay.kt): the same picture again, smaller, for the video encoder ----------------------
    //
    // The game's thread draws the picture shown into one of two small pictures of its own (a quick draw on the graphics
    // chip) and goes on. The replay's own thread, with a context sharing them, draws the newest into the encoder's surface
    // and hands it over: if the encoder is slow, that thread waits, never the game's.

    // Starts drawing for `next` (the encoder's surface, `width` by `height`), or stops with null. On the game's thread.
    bool record(ANativeWindow *next, int width, int height) {
        stopRecording();
        if (!next) return true;
        prepare();
        // A configuration the encoder can take, if there is one; else the screen's.
        EGLConfig recordable = config;
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT, EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8,
                               EGL_BLUE_SIZE, 8, EGL_RECORDABLE_ANDROID, EGL_TRUE, EGL_NONE};
        EGLint count = 0;
        if (!eglChooseConfig(display, want, &recordable, 1, &count) || count < 1) recordable = config;
        recWidth = width;
        recHeight = height;
        recLast = -1;
        recCost = 0;
        recQuit = false;
        recReady = recReading = -1;
        for (const EGLConfig tried : {recordable, config}) {
            recSurface = eglCreateWindowSurface(display, tried, next, nullptr);
            if (recSurface == EGL_NO_SURFACE) continue;
            const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
            recContext = eglCreateContext(display, tried, context, version);
            if (recContext != EGL_NO_CONTEXT) {
                // The replay's thread says whether it can draw there before this goes on.
                int started = 0;
                recThread = std::thread([this, &started] { recordLoop(started); });
                {
                    std::unique_lock<std::mutex> hold(recLock);
                    recWake.wait_for(hold, std::chrono::seconds(3), [&] { return started != 0; });
                    if (started == 0) recQuit = true; // too slow: it stops as soon as it can
                }
                if (started == 1) break;
                recWake.notify_all();
                recThread.join();
                eglDestroyContext(display, recContext);
                recContext = EGL_NO_CONTEXT;
            }
            eglDestroySurface(display, recSurface);
            recSurface = EGL_NO_SURFACE;
            if (tried == config) break;
        }
        if (recSurface == EGL_NO_SURFACE) {
            LOG("the replay's surface couldn't be drawn on: %x", eglGetError());
            ANativeWindow_release(next);
            return false;
        }
        recWindow = next;
        return true;
    }

    void stopRecording() {
        if (recThread.joinable()) {
            {
                std::lock_guard<std::mutex> hold(recLock);
                recQuit = true;
            }
            recWake.notify_all();
            recThread.join();
        }
        if (recContext != EGL_NO_CONTEXT) {
            eglDestroyContext(display, recContext);
            recContext = EGL_NO_CONTEXT;
        }
        if (recSurface != EGL_NO_SURFACE) {
            eglDestroySurface(display, recSurface);
            recSurface = EGL_NO_SURFACE;
        }
        if (recWindow) {
            ANativeWindow_release(recWindow);
            recWindow = nullptr;
        }
        // Its two pictures are let go in our own context, and whatever was current before is current again. With nowhere
        // to draw, they go with the context itself.
        if (hands[0].colour || hands[1].colour) {
            const EGLContext was = eglGetCurrentContext();
            const EGLSurface wasDraw = eglGetCurrentSurface(EGL_DRAW), wasRead = eglGetCurrentSurface(EGL_READ);
            const EGLSurface where = surface != EGL_NO_SURFACE ? surface : corner;
            if (where != EGL_NO_SURFACE && eglMakeCurrent(display, where, where, context)) {
                for (Hand &hand : hands) {
                    if (hand.fence) glDeleteSync(hand.fence);
                    if (hand.target) glDeleteFramebuffers(1, &hand.target);
                    if (hand.colour) glDeleteTextures(1, &hand.colour);
                }
                if (was != EGL_NO_CONTEXT) eglMakeCurrent(display, wasDraw, wasRead, was);
                else eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            }
        }
        for (Hand &hand : hands) hand = {};
    }

    // The replay's clock (the host's, without the time paused), set before each picture is drawn; and whether the game is
    // behind, when the replay leaves its picture out.
    double recordAt = 0;
    bool behind = false;
    std::atomic<bool> probing{false};
    std::atomic<int> probed{-1};

private:
    // One of the two small pictures: where it is drawn, when, and the fence the replay's thread waits on.
    struct Hand { GLuint colour = 0, target = 0; GLsync fence = nullptr; double at = 0; };
    Hand hands[2];
    std::mutex recLock;
    std::condition_variable recWake;
    int recReady = -1, recReading = -1; // the picture waiting for the replay's thread, the one it is drawing from
    bool recQuit = false;
    std::thread recThread;
    EGLContext recContext = EGL_NO_CONTEXT;

    // The picture just shown, fitted into a small picture of ours for the replay's thread, at most 30 a second, stamped
    // with the replay's clock. On the game's thread, our context current.
    void recordFrame(const Frame &frame, double shown) {
        // Never while the game is behind, and at most 30 a second: fewer where drawing it takes long, so it never takes more
        // than a quarter of the game's thread.
        if (!frame.width || !frame.height || behind || recordAt < recLast + std::max(1.0 / 30, recCost * 4) - 0.002) return;
        const double began = now();
        int slot;
        {
            std::lock_guard<std::mutex> hold(recLock);
            // A picture the replay hasn't taken yet is replaced by this newer one; the one it is drawing from is left alone.
            slot = recReady >= 0 ? recReady : recReading == 0 ? 1 : 0;
            recReady = -1;
        }
        Hand &hand = hands[slot];
        if (!hand.colour) {
            glGenTextures(1, &hand.colour);
            glBindTexture(GL_TEXTURE_2D, hand.colour);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, recWidth, recHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);
            for (const GLenum size : {GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER}) glTexParameteri(GL_TEXTURE_2D, size, GL_NEAREST);
            for (const GLenum side : {GL_TEXTURE_WRAP_S, GL_TEXTURE_WRAP_T}) glTexParameteri(GL_TEXTURE_2D, side, GL_CLAMP_TO_EDGE);
            glGenFramebuffers(1, &hand.target);
            glBindFramebuffer(GL_FRAMEBUFFER, hand.target);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, hand.colour, 0);
        }
        recLast = recordAt;
        glBindFramebuffer(GL_FRAMEBUFFER, hand.target);
        glDisable(GL_SCISSOR_TEST);
        glViewport(0, 0, recWidth, recHeight);
        glClearColor(0, 0, 0, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        int pw = recWidth, ph = int(std::lround(recWidth / shown));
        if (ph > recHeight) { ph = recHeight; pw = int(std::lround(recHeight * shown)); }
        glViewport((recWidth - pw) / 2, (recHeight - ph) / 2, pw, ph);
        glBindTexture(GL_TEXTURE_2D, frame.drawn3d ? targetColour : texture);
        paint(frame, pw, ph, effect == 5 && !frame.drawn3d);
        // The self-test's look at what was drawn for the encoder: the middle pixel, once when asked.
        if (probing.exchange(false)) {
            uint8_t middle[4] = {};
            glReadPixels(recWidth / 2, recHeight / 2, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, middle);
            probed = (middle[0] << 16) | (middle[1] << 8) | middle[2];
        }
        if (hand.fence) glDeleteSync(hand.fence);
        hand.fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0);
        glFlush();
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        hand.at = recordAt;
        {
            std::lock_guard<std::mutex> hold(recLock);
            recReady = slot;
        }
        recWake.notify_all();
        recCost += (now() - began - recCost) * 0.1;
    }

    // The replay's thread: each newest small picture into the encoder's surface, stamped with its time. `started` is 1
    // when it can draw there, -1 when it can't.
    void recordLoop(int &started) {
        const bool ok = eglMakeCurrent(display, recSurface, recSurface, recContext);
        {
            std::lock_guard<std::mutex> hold(recLock);
            started = ok ? 1 : -1;
        }
        recWake.notify_all();
        if (!ok) return;
        // Nothing is shown on this surface: it is handed to the encoder as soon as it is drawn.
        eglSwapInterval(display, 0);
        const GLuint copy = glCreateProgram();
        glAttachShader(copy, shader(GL_VERTEX_SHADER, plainCorners));
        glAttachShader(copy, shader(GL_FRAGMENT_SHADER, R"(#version 300 es
precision mediump float;
uniform sampler2D picture;
in vec2 uv;
out vec4 colour;
void main() { colour = vec4(texture(picture, uv).rgb, 1.0); })"));
        glLinkProgram(copy);
        using Stamp = EGLBoolean (*)(EGLDisplay, EGLSurface, EGLnsecsANDROID);
        static const auto stamp = reinterpret_cast<Stamp>(eglGetProcAddress("eglPresentationTimeANDROID"));
        while (true) {
            int slot;
            {
                std::unique_lock<std::mutex> hold(recLock);
                recWake.wait(hold, [this] { return recQuit || recReady >= 0; });
                if (recQuit) break;
                slot = recReady;
                recReady = -1;
                recReading = slot;
            }
            const Hand &hand = hands[slot];
            if (hand.fence) glWaitSync(hand.fence, 0, GL_TIMEOUT_IGNORED);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glViewport(0, 0, recWidth, recHeight);
            glUseProgram(copy);
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, hand.colour);
            glUniform1i(glGetUniformLocation(copy, "picture"), 0);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            if (stamp) stamp(display, recSurface, EGLnsecsANDROID(hand.at * 1e9));
            eglSwapBuffers(display, recSurface);
            std::lock_guard<std::mutex> hold(recLock);
            recReading = -1;
        }
        glDeleteProgram(copy);
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
    }

    ANativeWindow *recWindow = nullptr;
    EGLSurface recSurface = EGL_NO_SURFACE;
    int recWidth = 0, recHeight = 0;
    double recLast = -1;
    double recCost = 0; // seconds the game's thread spends on each, on average

    // The picture, `vw` by `vh` where the viewport is, with the screen effect. The frame's texture is bound.
    void paint(const Frame &frame, int vw, int vh, bool trail) {
        const float across = float(turn & 1 ? vh : vw), down = float(turn & 1 ? vw : vh);
        const float partX = frame.drawn3d ? float(frame.width) / float(targetWidth) : 1.0f;
        const float partY = frame.drawn3d ? float(frame.height) / float(targetHeight) : 1.0f;
        if (effect > 0 && effect <= 6) {
            const Look &look = ready(effect);
            glUseProgram(look.program);
            // The frame before, for the soft LCD; the same frame until there is one of the same size.
            glActiveTexture(GL_TEXTURE1);
            glBindTexture(GL_TEXTURE_2D, trail && before && beforeWidth == texWidth && beforeHeight == texHeight && beforeWide == texWide
                ? before : frame.drawn3d ? targetColour : texture);
            glActiveTexture(GL_TEXTURE0);
            glUniform1i(look.picture, 0);
            glUniform1i(look.before, 1);
            // Pictures of 480 lines or more are drawn on a grid of half as many, or a quarter, so the lines stay the
            // size of the console's own.
            float part = 1.0f;
            while (!twoScreens && frame.height * part > 300) part *= 0.5f;
            glUniform2f(look.grid, frame.width * part, frame.height * part);
            glUniform2f(look.output, across, down);
            glUniform1i(look.turn, turn);
            glUniform1i(look.swapped, frame.wide && !frame.drawn3d);
            glUniform1i(look.unlit, unlit);
            glUniform1i(look.flipped, frame.drawn3d && upward);
            glUniform2f(look.part, partX, partY);
        } else {
            glUseProgram(program);
            glUniform2f(sizeSlot, float(frame.width), float(frame.height));
            glUniform2f(scaleSlot, std::max(1.0f, across / float(frame.width)), std::max(1.0f, down / float(frame.height)));
            glUniform1i(turnSlot, turn);
            glUniform1i(swapSlot, frame.wide && !frame.drawn3d);
            glUniform1i(smoothSlot, smooth || frame.drawn3d);
            glUniform1i(flipSlot, frame.drawn3d && upward);
            glUniform2f(partSlot, partX, partY);
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

public:
    int left = 0, top = 0, right = 0, bottom = 0;
    bool smooth = false;
    GLuint target = 0;              // where a core that uses the graphics chip draws
    bool upward = false;            // and whether its first row is the lowest one
    float shape = 0;                // width over height; 0 is the game's own, below 0 fills the space out of shape
    bool cover = false;             // fills the space in shape, cutting the picture's edges off
    int effect = 0;                 // 1 LCD grid, 2 CRT, 3 scanlines, 4 Game Boy green, 5 soft LCD, 6 arcade CRT (effects.h)
    bool unlit = false;             // a Game Boy's screen: the LCD grid darkens mid-tones as those did
    bool twoScreens = false;        // tall because it is two screens, not because it has twice the lines
    int turn = 0;                   // quarter turns, counter-clockwise: WonderSwan and Lynx games played on their side
    float zoom = 1, dx = 0, dy = 0; // Adjust picture: the picture's size times this, moved by shares of its space
    bool glow = false;              // ambient glow around the picture
    std::atomic<int> placed[4]{};   // where the picture was last drawn: left, top, width, height
    float pieces[16]{};             // up to two pieces: their part of the picture (shares) and their place (pixels), 8 each
    int pieceCount = 0;

private:
    void prepare() {
        if (display != EGL_NO_DISPLAY) return;
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        eglInitialize(display, nullptr, nullptr);
        const EGLint want[] = {EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_WINDOW_BIT | EGL_PBUFFER_BIT,
                               EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE};
        EGLint count = 0;
        eglChooseConfig(display, want, &config, 1, &count);
        const EGLint version[] = {EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE};
        context = eglCreateContext(display, config, EGL_NO_CONTEXT, version);
    }

    // Back to the core's own context, when it has one.
    void rest() { if (coreContext != EGL_NO_CONTEXT) eglMakeCurrent(display, corner, corner, coreContext); }

    static GLuint shader(GLenum kind, const char *source) {
        const GLuint id = glCreateShader(kind);
        glShaderSource(id, 1, &source, nullptr);
        glCompileShader(id);
        GLint ok = 0;
        glGetShaderiv(id, GL_COMPILE_STATUS, &ok);
        if (!ok) {
            char text[512];
            glGetShaderInfoLog(id, sizeof text, nullptr, text);
            LOG("shader: %s", text);
            shaderProblems++;
        }
        return id;
    }

    // One screen effect's program, made the first time it is used.
    struct Look { GLuint program = 0; GLint picture = -1, before = -1, grid = -1, output = -1, turn = -1, swapped = -1, unlit = -1, flipped = -1, part = -1; };
    Look looks[6];

    const Look &ready(int which) {
        Look &look = looks[which - 1];
        if (look.program) return look;
        const char *bodies[] = {effects::lcd, effects::crt, effects::scanlines, effects::gameBoyGreen, effects::softLcd, effects::arcadeCrt};
        const bool lottes = which == 2 || which == 6;
        const std::string source = std::string(effects::common) + (lottes ? effects::lottes : "") + bodies[which - 1];
        look.program = glCreateProgram();
        glAttachShader(look.program, shader(GL_VERTEX_SHADER, corners));
        glAttachShader(look.program, shader(GL_FRAGMENT_SHADER, source.c_str()));
        glLinkProgram(look.program);
        look.picture = glGetUniformLocation(look.program, "picture");
        look.before = glGetUniformLocation(look.program, "before");
        look.grid = glGetUniformLocation(look.program, "grid");
        look.output = glGetUniformLocation(look.program, "outputSize");
        look.turn = glGetUniformLocation(look.program, "turn");
        look.swapped = glGetUniformLocation(look.program, "swapped");
        look.unlit = glGetUniformLocation(look.program, "unlit");
        look.flipped = glGetUniformLocation(look.program, "flipped");
        look.part = glGetUniformLocation(look.program, "part");
        return look;
    }

    // The whole target, unturned, with uv 0 to 1 from its first row.
    static constexpr const char *plainCorners = R"(#version 300 es
out vec2 uv;
void main() {
    vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    uv = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
})";

    static constexpr const char *corners = R"(#version 300 es
uniform int turn; // quarter turns, counter-clockwise
out vec2 at;
void main() {
    vec2 p = vec2(gl_VertexID & 1, gl_VertexID >> 1);
    at = vec2(p.x, 1.0 - p.y);
    if (turn == 1) at = vec2(1.0 - at.y, at.x);
    else if (turn == 2) at = 1.0 - at;
    else if (turn == 3) at = vec2(at.y, 1.0 - at.x);
    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
})";

    void build() {
        program = glCreateProgram();
        glAttachShader(program, shader(GL_VERTEX_SHADER, corners));
        // Sharp pixels of even size at any scale: each texel is flat, and only its edge is blended over one screen pixel.
        glAttachShader(program, shader(GL_FRAGMENT_SHADER, R"(#version 300 es
precision highp float;
uniform sampler2D picture;
uniform vec2 size;
uniform vec2 scale;
uniform bool swapped;
uniform bool smoothed;
uniform bool flipped;
uniform vec2 part; // how much of the texture the picture fills
in vec2 at;
out vec4 colour;
void main() {
    vec2 uv = at;
    if (!smoothed) {
        vec2 texel = at * size;
        vec2 base = floor(texel);
        vec2 d = fract(texel) - 0.5;
        vec2 range = 0.5 - 0.5 / scale;
        uv = (base + (d - clamp(d, -range, range)) * scale + 0.5) / size;
    }
    if (flipped) uv.y = 1.0 - uv.y;
    vec2 edge = 0.5 * part / size;
    uv = clamp(uv * part, edge, part - edge);
    vec3 c = texture(picture, uv).rgb;
    colour = vec4(swapped ? c.bgr : c, 1.0);
})"));
        glLinkProgram(program);
        sizeSlot = glGetUniformLocation(program, "size");
        scaleSlot = glGetUniformLocation(program, "scale");
        swapSlot = glGetUniformLocation(program, "swapped");
        smoothSlot = glGetUniformLocation(program, "smoothed");
        turnSlot = glGetUniformLocation(program, "turn");
        flipSlot = glGetUniformLocation(program, "flipped");
        partSlot = glGetUniformLocation(program, "part");
        glGenTextures(1, &texture);
        glBindTexture(GL_TEXTURE_2D, texture);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    }

    // Ambient glow. Each new frame is shrunk to 32 by 32, each point the average of 16 of the picture's, and mixed into
    // what is there, so the light follows the game slowly; that is softened and dimmed towards the edges into a second
    // 32 by 32 picture, and only that is stretched over the screen, where the game's picture leaves it: one look into a
    // tiny picture for each point of the bars. Every step on the full screen costs as much as the game's own picture
    // (a software renderer slowed games to a few frames a second when the softening was done there).
    static constexpr int GlowSize = 32;
    GLuint glowTarget = 0, glowColour = 0, glowDown = 0, glowUp = 0, glowShown = 0, glowShownTarget = 0, glowShow = 0;
    GLint glowPart = -1, glowSwapped = -1, glowFlipped = -1, glowTurn = -1;
    bool glowFresh = true;

    // The bars' glow: in the picture's space (l, t, w, h), outside the picture. The screen is cleared and bound.
    void showGlow(int sw, int sh, int l, int t, int w, int h, int px, int py, int pw, int ph) {
        glViewport(0, 0, sw, sh);
        glUseProgram(glowShow);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, glowShown);
        glEnable(GL_SCISSOR_TEST);
        const int x0 = std::clamp(l, 0, sw), y0 = std::clamp(t, 0, sh), x1 = std::clamp(l + w, 0, sw), y1 = std::clamp(t + h, 0, sh);
        const int top = std::clamp(py, y0, y1), bottom = std::clamp(py + ph, y0, y1), left = std::clamp(px, x0, x1), right = std::clamp(px + pw, x0, x1);
        // Above and below the picture across the space, then beside it. In GL's rows, counted from the bottom.
        const int bars[4][4] = {{x0, sh - top, x1 - x0, top - y0}, {x0, sh - y1, x1 - x0, y1 - bottom},
                                {x0, sh - bottom, left - x0, bottom - top}, {right, sh - bottom, x1 - right, bottom - top}};
        for (const auto &bar : bars) {
            if (bar[2] <= 0 || bar[3] <= 0) continue;
            glScissor(bar[0], bar[1], bar[2], bar[3]);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        }
        glDisable(GL_SCISSOR_TEST);
    }

    // The glow's two small pictures, from a new frame. Off the screen; nothing is read back or made again.
    void makeGlow(const Frame &frame, GLuint shown, bool changed) {
        if (!glowDown) {
            glowDown = glCreateProgram();
            glAttachShader(glowDown, shader(GL_VERTEX_SHADER, corners));
            glAttachShader(glowDown, shader(GL_FRAGMENT_SHADER, R"(#version 300 es
precision mediump float;
uniform sampler2D picture;
uniform vec2 part;
uniform bool swapped;
uniform bool flipped;
in vec2 at;
out vec4 colour;
void main() {
    vec3 sum = vec3(0.0);
    for (int y = 0; y < 4; y++) for (int x = 0; x < 4; x++) {
        vec2 uv = clamp(at + (vec2(float(x), float(y)) - 1.5) / 128.0, 0.0, 1.0);
        if (flipped) uv.y = 1.0 - uv.y;
        sum += texture(picture, uv * part).rgb;
    }
    vec3 c = sum / 16.0;
    colour = vec4(swapped ? c.bgr : c, 1.0);
})"));
            glLinkProgram(glowDown);
            glowPart = glGetUniformLocation(glowDown, "part");
            glowSwapped = glGetUniformLocation(glowDown, "swapped");
            glowFlipped = glGetUniformLocation(glowDown, "flipped");
            glowTurn = glGetUniformLocation(glowDown, "turn");
            glowUp = glCreateProgram();
            glAttachShader(glowUp, shader(GL_VERTEX_SHADER, plainCorners));
            // Each point leans to its own side's colour, takes some of the other side's and of the whole picture's (so a
            // dark edge still glows), with the colour lifted a little; then it is dimmed, more towards the screen's edges.
            glAttachShader(glowUp, shader(GL_FRAGMENT_SHADER, R"(#version 300 es
precision mediump float;
uniform sampler2D glow;
in vec2 uv;
out vec4 colour;
void main() {
    vec3 own = vec3(0.0);
    for (int y = -1; y <= 1; y++) for (int x = -1; x <= 1; x++) own += texture(glow, uv + vec2(float(x), float(y)) / 20.0).rgb;
    own /= 9.0;
    vec3 other = texture(glow, vec2(1.0 - uv.x, uv.y)).rgb;
    vec3 whole = textureLod(glow, vec2(0.5), 5.0).rgb;
    vec3 c = 0.5 * own + 0.2 * other + 0.3 * whole;
    float grey = dot(c, vec3(0.299, 0.587, 0.114));
    c = clamp((grey + (c - grey) * 1.35) * 0.9, 0.0, 1.0);
    float edge = clamp(length(uv - 0.5) / 0.75, 0.0, 1.0);
    colour = vec4(c * 0.7 * mix(0.9, 0.25, edge * edge), 1.0);
})"));
            glLinkProgram(glowUp);
            glGenTextures(1, &glowColour);
            glBindTexture(GL_TEXTURE_2D, glowColour);
            glTexStorage2D(GL_TEXTURE_2D, 6, GL_RGBA8, GlowSize, GlowSize);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glGenFramebuffers(1, &glowTarget);
            glBindFramebuffer(GL_FRAMEBUFFER, glowTarget);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, glowColour, 0);
            glGenTextures(1, &glowShown);
            glBindTexture(GL_TEXTURE_2D, glowShown);
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, GlowSize, GlowSize);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glGenFramebuffers(1, &glowShownTarget);
            glBindFramebuffer(GL_FRAMEBUFFER, glowShownTarget);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, glowShown, 0);
            glowShow = glCreateProgram();
            glAttachShader(glowShow, shader(GL_VERTEX_SHADER, plainCorners));
            glAttachShader(glowShow, shader(GL_FRAGMENT_SHADER, R"(#version 300 es
precision mediump float;
uniform sampler2D glow;
in vec2 uv;
out vec4 colour;
void main() { colour = texture(glow, uv); })"));
            glLinkProgram(glowShow);
            glBindFramebuffer(GL_FRAMEBUFFER, 0);
            glowFresh = true;
        }
        glActiveTexture(GL_TEXTURE0);
        if (changed || glowFresh) {
            glBindFramebuffer(GL_FRAMEBUFFER, glowTarget);
            glViewport(0, 0, GlowSize, GlowSize);
            glUseProgram(glowDown);
            glBindTexture(GL_TEXTURE_2D, shown);
            glUniform2f(glowPart, frame.drawn3d ? float(frame.width) / float(targetWidth) : 1.0f, frame.drawn3d ? float(frame.height) / float(targetHeight) : 1.0f);
            glUniform1i(glowSwapped, frame.wide && !frame.drawn3d);
            glUniform1i(glowFlipped, frame.drawn3d && upward);
            glUniform1i(glowTurn, turn);
            // A new frame is a seventh of the light: a scene's change takes about a quarter of a second to reach it.
            glEnable(GL_BLEND);
            const float share = glowFresh ? 1.0f : 0.15f;
            glBlendColor(0, 0, 0, share);
            glBlendFunc(GL_CONSTANT_ALPHA, GL_ONE_MINUS_CONSTANT_ALPHA);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glDisable(GL_BLEND);
            glBindTexture(GL_TEXTURE_2D, glowColour);
            glGenerateMipmap(GL_TEXTURE_2D);
            // Softened, mixed and dimmed, still 32 by 32.
            glBindFramebuffer(GL_FRAMEBUFFER, glowShownTarget);
            glUseProgram(glowUp);
            glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
            glowFresh = false;
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
    }

    ANativeWindow *window = nullptr;
    EGLDisplay display = EGL_NO_DISPLAY;
    EGLConfig config = nullptr;
    EGLContext context = EGL_NO_CONTEXT;
    EGLSurface surface = EGL_NO_SURFACE;
    GLuint program = 0, texture = 0;
    GLint sizeSlot = -1, scaleSlot = -1, swapSlot = -1, smoothSlot = -1, turnSlot = -1, flipSlot = -1, partSlot = -1;
    EGLContext coreContext = EGL_NO_CONTEXT;
    EGLSurface corner = EGL_NO_SURFACE;
    GLuint targetColour = 0, targetDepth = 0;
    unsigned targetWidth = 0, targetHeight = 0;
    unsigned texWidth = 0, texHeight = 0;
    bool texWide = false, fresh = true;
    GLuint before = 0;              // the frame before, for the soft LCD
    unsigned beforeWidth = 0, beforeHeight = 0;
    bool beforeWide = false;
};

// ---- The core --------------------------------------------------------------------------------------------------

struct Core {
    void (*set_environment)(retro_environment_t);
    void (*set_video_refresh)(retro_video_refresh_t);
    void (*set_audio_sample)(retro_audio_sample_t);
    void (*set_audio_sample_batch)(retro_audio_sample_batch_t);
    void (*set_input_poll)(retro_input_poll_t);
    void (*set_input_state)(retro_input_state_t);
    void (*init)();
    void (*deinit)();
    void (*get_system_info)(retro_system_info *);
    void (*get_system_av_info)(retro_system_av_info *);
    void (*set_controller_port_device)(unsigned, unsigned);
    void (*reset)();
    void (*run)();
    size_t (*serialize_size)();
    bool (*serialize)(void *, size_t);
    bool (*unserialize)(const void *, size_t);
    bool (*load_game)(const retro_game_info *);
    void (*unload_game)();
    void *(*get_memory_data)(unsigned);
    size_t (*get_memory_size)(unsigned);
    // The player's cheats (Cheats.kt): what each emulator takes, when it does. None of them is needed to play.
    void (*cheat_reset)() = nullptr;
    void (*cheat_set)(unsigned, bool, const char *) = nullptr;
    bool (*dolphin_cheats)(const uint32_t *, size_t) = nullptr;   // cores/patches/dolphin-0007
    bool (*dolphin_disc)(char *, uint16_t *) = nullptr;
    bool (*psp_cheats)(const uint32_t *, size_t) = nullptr;       // ppsspp-0002
    void (*dreamcast_cheats)(const uint32_t *, unsigned) = nullptr; // flycast-0002
    uint64_t (*title_3ds)() = nullptr;                              // azahar-0006
    bool (*nvram_flush)() = nullptr;                                // mame-0002: an arcade game's settings and scores, written now
    bool (*link_cable)(const void *) = nullptr;                     // mgba-0002: a Game Boy's link cable, plugged in or out

    // A core stays loaded once opened, as on the iPhone: unloading a library whose threads or thread-locals are
    // still winding down can crash, and retro_deinit already frees what a game used.
    bool open(const char *name) {
        void *library = dlopen(name, RTLD_NOW | RTLD_LOCAL);
        if (!library) {
            LOG("dlopen %s: %s", name, dlerror());
            return false;
        }
        bool ok = true;
        auto find = [&](auto &slot, const char *symbol) {
            slot = reinterpret_cast<std::decay_t<decltype(slot)>>(dlsym(library, symbol));
            if (!slot) {
                LOG("missing %s", symbol);
                ok = false;
            }
        };
#define FIND(name) find(name, "retro_" #name)
        FIND(set_environment); FIND(set_video_refresh); FIND(set_audio_sample); FIND(set_audio_sample_batch);
        FIND(set_input_poll); FIND(set_input_state); FIND(init); FIND(deinit); FIND(get_system_info);
        FIND(get_system_av_info); FIND(set_controller_port_device); FIND(reset); FIND(run); FIND(serialize_size);
        FIND(serialize); FIND(unserialize); FIND(load_game); FIND(unload_game); FIND(get_memory_data); FIND(get_memory_size);
#undef FIND
        auto extra = [&](auto &slot, const char *symbol) { slot = reinterpret_cast<std::decay_t<decltype(slot)>>(dlsym(library, symbol)); };
        extra(cheat_reset, "retro_cheat_reset");
        extra(cheat_set, "retro_cheat_set");
        extra(dolphin_cheats, "texel_dolphin_set_direct_cheats");
        extra(dolphin_disc, "texel_dolphin_get_disc_id");
        extra(psp_cheats, "retro_texel_set_psp_cheats");
        extra(dreamcast_cheats, "retro_texel_set_dreamcast_ram_cheats");
        extra(title_3ds, "retro_texel_get_3ds_title_id");
        extra(nvram_flush, "retro_kestrel_nvram_flush");
        extra(link_cable, "retro_kestrel_link");
        return ok;
    }
};

struct Pad {
    std::atomic<uint32_t> buttons{0};
    std::atomic<int16_t> axes[4]{};
};

bool writeWhole(const std::string &path, const void *data, size_t size) {
    const std::string part = path + ".part";
    FILE *file = fopen(part.c_str(), "wb");
    if (!file) return false;
    const bool ok = fwrite(data, 1, size, file) == size && fflush(file) == 0 && fsync(fileno(file)) == 0;
    fclose(file);
    if (!ok) {
        remove(part.c_str());
        return false;
    }
    return rename(part.c_str(), path.c_str()) == 0;
}

bool readWhole(const std::string &path, std::vector<uint8_t> &out) {
    FILE *file = fopen(path.c_str(), "rb");
    if (!file) return false;
    fseek(file, 0, SEEK_END);
    const long size = ftell(file);
    fseek(file, 0, SEEK_SET);
    out.resize(size > 0 ? size_t(size) : 0);
    const bool ok = fread(out.data(), 1, out.size(), file) == out.size();
    fclose(file);
    return ok;
}

// The link cable (cores/patches/mgba-0002, emulation/LinkCable.kt): the Game Boy's serial bytes, from the game's thread to
// Kotlin's and back. One game plays at a time, so one pair of queues.
namespace cable {
struct Table {
    unsigned version;
    void (*send)(uint8_t);
    int (*receive)();
};
std::mutex lock;
std::condition_variable sent;
std::deque<uint8_t> in, out;
void send(uint8_t value) {
    {
        std::lock_guard<std::mutex> hold(lock);
        if (out.size() < 65536) out.push_back(value);
    }
    sent.notify_all();
}
int receive() {
    std::lock_guard<std::mutex> hold(lock);
    if (in.empty()) return -1;
    const int value = in.front();
    in.pop_front();
    return value;
}
void clear() {
    std::lock_guard<std::mutex> hold(lock);
    in.clear();
    out.clear();
}
const Table table{1, send, receive};
} // namespace cable

// Online play: Kotlin's Room, asked on the game's thread before and after each frame. The game's thread only.
struct Room {
    JNIEnv *env;
    jobject object;
    jintArray seats;
    jmethodID before, pads, after;

    Room(JNIEnv *env, jobject global) : env(env), object(global) {
        jclass type = env->GetObjectClass(global);
        before = env->GetMethodID(type, "before", "()I");
        pads = env->GetMethodID(type, "pads", "([I)V");
        after = env->GetMethodID(type, "after", "()V");
        env->DeleteLocalRef(type);
        jintArray local = env->NewIntArray(20);
        seats = static_cast<jintArray>(env->NewGlobalRef(local));
        env->DeleteLocalRef(local);
    }
    ~Room() {
        env->DeleteGlobalRef(seats);
        env->DeleteGlobalRef(object);
    }
    Room(const Room &) = delete;

    // A mistake in there ends the room, not the game.
    bool failed() {
        if (!env->ExceptionCheck()) return false;
        env->ExceptionDescribe();
        env->ExceptionClear();
        return true;
    }
};

// Where the pixel shown at x, y is in a frame, with the same turn the shader makes.
size_t spot(const Frame &f, int turn, unsigned x, unsigned y) {
    const size_t width = turn & 1 ? f.height : f.width, k = y * width + x;
    return turn == 1 ? size_t(x) * f.width + (f.width - 1 - y)
         : turn == 2 ? size_t(f.width) * f.height - 1 - k
         : turn == 3 ? size_t(f.height - 1 - x) * f.width + y : k;
}

uint32_t colour(const Frame &f, size_t i) {
    if (f.wide) return reinterpret_cast<const uint32_t *>(f.pixels.data())[i] | 0xFF000000u;
    const uint16_t p = reinterpret_cast<const uint16_t *>(f.pixels.data())[i];
    const unsigned r = p >> 11, g = (p >> 5) & 63, b = p & 31;
    return 0xFF000000u | ((r * 255 / 31) << 16) | ((g * 255 / 63) << 8) | (b * 255 / 31);
}

// The last stretch of a game, to go back to: its state and a small picture every quarter of a second. Only the newest
// state is kept whole. Each older one is what differs from the one after it, so letting go of the oldest costs nothing
// and a minute of a game takes a few megabytes. The game's thread only.
class Rewind {
public:
    static constexpr int Every = 15;                  // frames
    static constexpr size_t Budget = size_t(160) << 20, Largest = size_t(20) << 20;

    struct Preview {
        unsigned width = 0, height = 0;
        double shape = 1;
        std::vector<uint16_t> pixels;
    };
    struct Moment {
        uint64_t at = 0;
        bool whole = false;
        std::vector<uint8_t> state; // empty for the newest
        std::shared_ptr<Preview> picture;
        bool own = false;           // the first moment with this picture
    };

    std::deque<Moment> moments;
    size_t used = 0;
    unsigned limit = 0, pictureEvery = 1, sincePicture = 0;

    void clear() {
        moments.clear();
        newest = {};
        used = 0;
        sincePicture = 0;
    }

    // Whether the next moment gets a picture of its own.
    bool due() const { return moments.empty() || sincePicture + 1 >= pictureEvery; }

    // `state` is swapped for a buffer to use again.
    void add(std::vector<uint8_t> &state, uint64_t at, const Frame &frame, int turn, double aspect) {
        if (!moments.empty()) {
            Moment &last = moments.back();
            last.whole = newest.size() != state.size();
            last.state = last.whole ? newest : difference(newest, state);
            used += last.state.size();
        }
        used += state.size() - newest.size();
        newest.swap(state);
        Moment next;
        next.at = at;
        if (!moments.empty() && ++sincePicture < pictureEvery) {
            next.picture = moments.back().picture;
        } else {
            sincePicture = 0;
            next.picture = small(frame, turn, aspect);
            next.own = true;
            used += next.picture->pixels.size() * 2;
        }
        moments.push_back(std::move(next));
        while (moments.size() > 1 && (moments.size() > limit || used > Budget)) {
            Moment &first = moments.front();
            used -= first.state.size();
            if (first.own) {
                // The next one may still show the same picture.
                if (moments[1].picture == first.picture) moments[1].own = true;
                else used -= first.picture->pixels.size() * 2;
            }
            moments.pop_front();
        }
    }

    std::vector<uint8_t> state(size_t index) const {
        std::vector<uint8_t> now = newest;
        for (size_t i = moments.size() - 1; i-- > index;) {
            if (moments[i].whole) now = moments[i].state;
            else apply(moments[i].state, now);
        }
        return now;
    }

    // Everything after this moment never happened.
    void keep(size_t index, std::vector<uint8_t> &&state) {
        while (moments.size() > index + 1) {
            used -= moments.back().state.size();
            if (moments.back().own) used -= moments.back().picture->pixels.size() * 2;
            moments.pop_back();
        }
        used -= moments.back().state.size();
        moments.back().state = {};
        moments.back().whole = false;
        used += state.size();
        used -= newest.size();
        newest = std::move(state);
        sincePicture = pictureEvery; // the next one gets a picture of its own
    }

private:
    std::vector<uint8_t> newest, scratch;

    // Runs of eight bytes: how many are the same in both, how many aren't, and the older ones of those. The bytes left
    // over at the end are always kept.
    const std::vector<uint8_t> &difference(const std::vector<uint8_t> &older, const std::vector<uint8_t> &newer) {
        scratch.clear();
        const size_t words = older.size() / 8;
        auto differs = [&](size_t i) { return memcmp(&older[i * 8], &newer[i * 8], 8) != 0; };
        auto put = [&](const void *data, size_t size) {
            const size_t at = scratch.size();
            scratch.resize(at + size);
            memcpy(&scratch[at], data, size);
        };
        for (size_t i = 0; i < words;) {
            uint32_t run[2] = {0, 0};
            while (i < words && !differs(i)) i++, run[0]++;
            const size_t from = i;
            while (i < words && differs(i)) i++, run[1]++;
            put(run, sizeof run);
            if (run[1]) put(&older[from * 8], size_t(run[1]) * 8);
        }
        if (older.size() % 8) put(&older[words * 8], older.size() % 8);
        return scratch;
    }

    static void apply(const std::vector<uint8_t> &change, std::vector<uint8_t> &state) {
        const size_t words = state.size() / 8, rest = state.size() % 8;
        size_t at = 0;
        for (size_t i = 0; i < words;) {
            uint32_t run[2];
            memcpy(run, &change[at], sizeof run);
            at += sizeof run;
            i += run[0];
            if (run[1]) memcpy(&state[i * 8], &change[at], size_t(run[1]) * 8);
            at += size_t(run[1]) * 8;
            i += run[1];
        }
        if (rest) memcpy(&state[words * 8], &change[at], rest);
    }

    static std::shared_ptr<Preview> small(const Frame &f, int turn, double aspect) {
        auto out = std::make_shared<Preview>();
        if (!f.width || !f.height) return out;
        const unsigned width = turn & 1 ? f.height : f.width, height = turn & 1 ? f.width : f.height;
        const unsigned longest = std::max(width, height), to = std::min(longest, 320u);
        out->width = std::max(1u, width * to / longest);
        out->height = std::max(1u, height * to / longest);
        out->shape = turn & 1 ? 1.0 / aspect : aspect;
        out->pixels.resize(size_t(out->width) * out->height);
        for (unsigned y = 0; y < out->height; y++) {
            for (unsigned x = 0; x < out->width; x++) {
                const uint32_t c = colour(f, spot(f, turn, x * width / out->width, y * height / out->height));
                out->pixels[size_t(y) * out->width + x] = uint16_t(((c >> 8) & 0xF800) | ((c >> 5) & 0x07E0) | ((c >> 3) & 0x1F));
            }
        }
        return out;
    }
};

struct Request {
    bool room = false; // for online play: a pad in every port
    std::string core, path, system, saves, battery, content;
    std::vector<uint8_t> data;
    std::map<std::string, std::string> options;
};

class Host {
public:
    static Host *current;
    Pad pads[4];
    std::atomic<int16_t> pointX{0}, pointY{0};
    std::atomic<bool> pointing{false};
    // Where the emulator's pointer is centred on the picture, and how far half its range reaches. Dolphin's sits low:
    // measured on the iPhone with the same dolphin_ir_pitch.
    float centreX = 0.5f, centreY = 0.5f, reachX = 0.5f, reachY = 0.5f;
    void point(float x, float y) { // from 0 to 1 across the picture and down it
        pointX = int16_t(std::clamp((std::clamp(x, 0.0f, 1.0f) - centreX) / reachX, -1.0f, 1.0f) * 32767);
        pointY = int16_t(std::clamp((std::clamp(y, 0.0f, 1.0f) - centreY) / reachY, -1.0f, 1.0f) * 32767);
    }
    Sound sound;
    Picture picture;
    Frame frame;
    Core core{};
    std::atomic<float> speed{1.0f};
    std::atomic<uint8_t> rumble[4][2]{};  // each player's strong and weak motor, as the game last asked
    std::atomic<int> aheadNews{0};        // what run-ahead has to tell the player: 1 stepped down, 2 too slow, 3 can't go back, 4 no states, 5 the emulator gave up on the game
    int ahead = 0, aheadSlow = 0, aheadMisses = 0;
    std::atomic<uint64_t> frames{0};
    // Battery saver (emulation/BatterySaver.kt): at most about 30 pictures a second shown of a 50 or 60 a second game,
    // which still makes every frame. And how many the game loop has shown, for the self-test.
    std::atomic<bool> capped{false};
    std::atomic<uint64_t> presented{0};
    double shownRate() const { return capped && fps > 40 ? fps / 2 : fps; }
    // The replay's clock: the device's, in seconds, without the time the game was paused.
    std::atomic<double> pausedAt{0}, pausedFor{0};
    double clock() const {
        const double at = pausedAt.load();
        return (at > 0 ? at : now()) - pausedFor.load();
    }
    std::string coreName;
    double aspect = 4.0 / 3.0, fps = 60;
    // A game on several discs (a .m3u): how its emulator changes them, when it can. The extended interface begins with the
    // plain one's calls, which are all this uses.
    retro_disk_control_ext_callback disks{};

    // How many discs the emulator was given, and which is in (from 0); {0, 0} when it has no list. On the game's thread.
    std::pair<unsigned, unsigned> discs() const {
        if (!disks.get_num_images || !disks.get_image_index) return {0, 0};
        return {disks.get_num_images(), disks.get_image_index()};
    }

    // The next disc in, with the tray opened and closed as on the console: its number from 0, or -1 if the emulator
    // refused (the disc that was in stays in). What came before can't be gone back to. On the game's thread.
    int nextDisc() {
        if (!disks.set_eject_state || !disks.set_image_index || !disks.get_image_index || !disks.get_num_images) return -1;
        const unsigned count = disks.get_num_images(), was = disks.get_image_index();
        if (count < 2 || !disks.set_eject_state(true)) return -1;
        const unsigned next = (was + 1) % count;
        if (!disks.set_image_index(next) || !disks.set_eject_state(false)) {
            disks.set_image_index(was);
            disks.set_eject_state(false);
            return -1;
        }
        rewind.clear();
        LOG("disc %u of %u in", next + 1, count);
        return int(next);
    }

    // Empty when the game started, else what went wrong, in words for the player.
    std::string start(Request &&next) {
        request = std::move(next);
        thread = std::thread([this] {
            std::string result = load();
            const bool ok = result.empty();
            {
                std::lock_guard<std::mutex> hold(lock);
                problem = std::move(result);
                ready = true;
                alive = ok;
            }
            answered.notify_all();
            if (ok) loop();
            unload();
        });
        std::string result;
        {
            std::unique_lock<std::mutex> hold(lock);
            answered.wait(hold, [&] { return ready; });
            result = problem;
        }
        if (!result.empty()) thread.join();
        return result;
    }

    void stop() {
        {
            std::lock_guard<std::mutex> hold(lock);
            quitting = true;
        }
        wake.notify_all();
        if (thread.joinable()) thread.join();
    }

    // Runs `work` on the game's thread and waits for it. A room already is on it, between two frames.
    void call(std::function<void()> job) {
        if (std::this_thread::get_id() == thread.get_id()) return job();
        std::unique_lock<std::mutex> hold(lock);
        if (!alive) return;
        const uint64_t ticket = ++issued;
        work.push_back(std::move(job));
        wake.notify_all();
        answered.wait(hold, [&] { return finished >= ticket || !alive; });
    }

    // A player's controller again, on the game's thread (WiiMotion.kt). Never in a room, where every device plays alike.
    void device(unsigned port, unsigned device) {
        call([this, port, device] {
            if (!loaded || room || port > 3) return;
            core.set_controller_port_device(port, device);
            devices[port] = device;
        });
    }

    // The player's cheats (Cheats.kt, CheatWay), on the game's thread. 0 and 4: retro_cheat_set, one code each. 1 and 2:
    // Dolphin's and PPSSPP's direct writes, pairs of words. 3: Flycast's RAM writes and 5: our own, each an offset, a width
    // in bytes and a value. How many were taken; -1 when this emulator takes none of that way.
    struct MemoryWrite { uint32_t offset, width, value; };
    std::vector<MemoryWrite> memoryWrites;
    int cheats(int way, const std::vector<std::string> &codes, const std::vector<uint32_t> &words) {
        switch (way) {
        case 0: case 4:
            if (!core.cheat_reset || !core.cheat_set) return -1;
            core.cheat_reset();
            for (size_t i = 0; i < codes.size(); i++) core.cheat_set(unsigned(i), true, codes[i].c_str());
            return int(codes.size());
        case 1:
            if (!core.dolphin_cheats) return -1;
            return core.dolphin_cheats(words.data(), words.size() / 2) ? int(words.size() / 2) : 0;
        case 2:
            if (!core.psp_cheats) return -1;
            return core.psp_cheats(words.data(), words.size() / 2) ? int(words.size() / 2) : 0;
        case 3:
            if (!core.dreamcast_cheats) return -1;
            core.dreamcast_cheats(words.data(), unsigned(words.size() / 3));
            return int(words.size() / 3);
        case 5: {
            memoryWrites.clear();
            const size_t size = core.get_memory_data(RETRO_MEMORY_SYSTEM_RAM) ? core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM) : 0;
            if (!size) return -1;
            for (size_t i = 0; i + 2 < words.size(); i += 3) {
                const uint32_t offset = words[i], width = words[i + 1];
                if ((width == 1 || width == 2 || width == 4) && offset < size && width <= size - offset)
                    memoryWrites.push_back({offset, width, words[i + 2]});
            }
            return int(memoryWrites.size());
        }
        default:
            return -1;
        }
    }
    // Our own memory cheats, after each frame: the values stay as the player set them. Least significant byte first.
    void writeCheats() {
        auto *memory = static_cast<uint8_t *>(core.get_memory_data(RETRO_MEMORY_SYSTEM_RAM));
        const size_t size = memory ? core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM) : 0;
        for (const auto &write : memoryWrites) {
            if (write.offset >= size || write.width > size - write.offset) continue;
            for (uint32_t i = 0; i < write.width; i++) memory[write.offset + i] = uint8_t(write.value >> (8 * i));
        }
    }

    // An option changed while the game runs; the emulator hears of it when it next asks. On the game's thread.
    void choose(const std::string &name, const std::string &value) {
        auto &now = values[name];
        if (now == value) return;
        now = value;
        changed = true;
    }

    void run(bool on) {
        {
            std::lock_guard<std::mutex> hold(lock);
            running = on;
            if (!on && pausedAt.load() == 0) pausedAt = now();
            if (on && pausedAt.load() > 0) {
                pausedFor = pausedFor.load() + now() - pausedAt.load();
                pausedAt = 0;
            }
        }
        sound.silent = !on;
        wake.notify_all();
    }

    bool save(const std::string &path) {
        // Only the copy is made on the game's thread, so saving while it plays isn't felt.
        const std::vector<uint8_t> now = state();
        size_t size = now.size();
        // The PlayStation 2's always has the same 68 MB, most of it empty: the state itself says where it ends.
        if (size && request.core.find("armsx2") != std::string::npos) while (size > 64 && !now[size - 1]) size--;
        return size && writeWhole(path, now.data(), std::min(now.size(), size + 64));
    }

    // The game from the start: the achievements start over with it.
    void restart() {
        call([this] {
            core.reset();
            if (achieving) kra_reset();
        });
    }

    bool restore(const std::string &path) {
        bool ok = false;
        call([&] {
            std::vector<uint8_t> state;
            if (!readWhole(path, state) || state.empty()) return;
            // Some emulators only wake with the first frames, and until then have no state to replace.
            for (int tries = 0; !played && tries < 10 && !core.serialize_size(); tries++) core.run();
            ok = core.unserialize(state.data(), state.size());
            if (ok && achieving) kra_reset();
            // One frame, so a paused game shows where it is now.
            if (ok) {
                core.run();
                present(true);
            }
        });
        return ok;
    }

    // How far back the game can go: so many moments, with a picture for every so many. None turns it off.
    void remember(unsigned limit, unsigned pictureEvery) {
        call([&] {
            if (limit == rewind.limit && pictureEvery == rewind.pictureEvery) return;
            rewind.clear();
            rewind.limit = limit;
            rewind.pictureEvery = std::max(1u, pictureEvery);
            rewindOff = rewindSlow = rewindMisses = sinceMoment = 0;
            rewindEvery = paceEvery;
        });
    }

    // How often a moment is kept, in frames; and, where that may slow the game (Kestrel Labs' rewind on consoles with large
    // states), how far apart they may grow, how long keeping one may take, in frames, and the largest state kept. Others
    // keep Rewind's own pace, turned off after eight slow moments as before.
    void rewindPace(unsigned every, unsigned most, double budget, size_t largest) {
        call([&] {
            every = std::max(1u, every);
            most = std::max(every, most);
            if (every == paceEvery && most == paceMost && budget == paceBudget && largest == paceLargest) return;
            paceEvery = rewindEvery = every;
            paceMost = most;
            paceBudget = budget;
            paceLargest = largest;
            rewind.clear();
            rewindOff = rewindSlow = rewindMisses = sinceMoment = 0;
        });
    }

    // Why there is nothing to go back to (0 no reason, 1 it slowed the game, 2 it has no states, 3 turned off), the
    // frame the game is at, and the frame of every moment, the oldest first. The last one is now.
    std::vector<jint> moments() {
        std::vector<jint> out;
        call([&] {
            if (rewind.limit && !rewindOff && !room && !rewind.moments.empty() && rewind.moments.back().at != played) moment();
            out.push_back(rewind.limit && !room ? rewindOff : 3);
            out.push_back(jint(played));
            if (!room) for (const auto &one : rewind.moments) out.push_back(jint(one.at));
        });
        return out;
    }

    // Like `picture`: width, height, shape, then one ARGB value a pixel.
    std::vector<jint> momentPicture(size_t index) {
        std::vector<jint> out;
        call([&] {
            if (index >= rewind.moments.size()) return;
            const Rewind::Preview &p = *rewind.moments[index].picture;
            if (p.pixels.empty()) return;
            out.reserve(p.pixels.size() + 3);
            out.push_back(jint(p.width));
            out.push_back(jint(p.height));
            out.push_back(jint(p.shape * 10000));
            for (const uint16_t c : p.pixels) {
                const unsigned r = c >> 11, g = (c >> 5) & 63, b = c & 31;
                out.push_back(jint(0xFF000000u | ((r * 255 / 31) << 16) | ((g * 255 / 63) << 8) | (b * 255 / 31)));
            }
        });
        return out;
    }

    // Plays on from a moment; what came after it is forgotten. When the game can't go there it stays where it is.
    bool goBack(size_t index) {
        bool ok = false;
        call([&] {
            if (room || index >= rewind.moments.size()) return;
            std::vector<uint8_t> then = rewind.state(index);
            std::vector<uint8_t> now(core.serialize_size());
            const bool safe = !now.empty() && core.serialize(now.data(), now.size());
            if (!core.unserialize(then.data(), then.size())) {
                if (safe) core.unserialize(now.data(), now.size());
                return;
            }
            played = rewind.moments[index].at;
            if (achieving) kra_reset();
            rewind.keep(index, std::move(then));
            sinceMoment = 0;
            core.run();
            played++;
            present(true);
            ok = true;
        });
        return ok;
    }

    // Whether the game comes out the same when it goes back to a state and plays on: what run-ahead relies on. Every
    // picture has to be the same, and the console's memory after it. The states themselves needn't be: some cores keep
    // a place in their sound buffer or a clock of their own in them, which says nothing about the game.
    // 1 the same, 0 not, -1 without states. It leaves the game where the second run ended.
    int exact(int count) {
        int result = -1;
        call([&] {
            if (linked) return;
            std::vector<uint8_t> first(core.serialize_size());
            if (first.empty() || !core.serialize(first.data(), first.size())) return;
            sound.muted = true;
            auto sum = [](const void *data, size_t size) {
                return data && size ? std::hash<std::string_view>{}(std::string_view(static_cast<const char *>(data), size)) : 0;
            };
            auto play = [&] {
                std::vector<size_t> seen;
                for (int i = 0; i < count; i++) {
                    core.run();
                    seen.push_back(sum(frame.pixels.data(), frame.pixels.size()));
                    seen.push_back(sum(core.get_memory_data(RETRO_MEMORY_SYSTEM_RAM), core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM)));
                }
                return seen;
            };
            const auto one = play();
            if (core.unserialize(first.data(), first.size())) {
                const auto two = play();
                const size_t at = size_t(std::mismatch(one.begin(), one.end(), two.begin()).first - one.begin());
                result = at == one.size();
                if (!result) LOG("exact: frame %zu has another %s", at / 2, at % 2 ? "memory" : "picture");
                if (!core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM)) LOG("exact: no memory to compare, only pictures");
            }
            sound.muted = false;
        });
        return result;
    }

    // SHA-1 (FIPS 180-4), for the online test's lines: a console's whole states don't all fit in the app's memory at once.
    static std::vector<uint8_t> sha1(const uint8_t *data, size_t size) {
        uint32_t h[5] = {0x67452301, 0xEFCDAB89, 0x98BADCFE, 0x10325476, 0xC3D2E1F0};
        auto rol = [](uint32_t x, int n) { return (x << n) | (x >> (32 - n)); };
        auto block = [&](const uint8_t *b) {
            uint32_t w[80];
            for (int i = 0; i < 16; i++) w[i] = uint32_t(b[i * 4]) << 24 | uint32_t(b[i * 4 + 1]) << 16 | uint32_t(b[i * 4 + 2]) << 8 | b[i * 4 + 3];
            for (int i = 16; i < 80; i++) w[i] = rol(w[i - 3] ^ w[i - 8] ^ w[i - 14] ^ w[i - 16], 1);
            uint32_t a = h[0], bb = h[1], c = h[2], d = h[3], e = h[4];
            for (int i = 0; i < 80; i++) {
                uint32_t f, k;
                if (i < 20) { f = (bb & c) | (~bb & d); k = 0x5A827999; }
                else if (i < 40) { f = bb ^ c ^ d; k = 0x6ED9EBA1; }
                else if (i < 60) { f = (bb & c) | (bb & d) | (c & d); k = 0x8F1BBCDC; }
                else { f = bb ^ c ^ d; k = 0xCA62C1D6; }
                const uint32_t t = rol(a, 5) + f + e + k + w[i];
                e = d; d = c; c = rol(bb, 30); bb = a; a = t;
            }
            h[0] += a; h[1] += bb; h[2] += c; h[3] += d; h[4] += e;
        };
        size_t at = 0;
        for (; at + 64 <= size; at += 64) block(data + at);
        uint8_t tail[128] = {};
        const size_t left = size - at;
        if (left) memcpy(tail, data + at, left);
        tail[left] = 0x80;
        const size_t end = left < 56 ? 64 : 128;
        const uint64_t bits = uint64_t(size) * 8;
        for (int i = 0; i < 8; i++) tail[end - 1 - i] = uint8_t(bits >> (i * 8));
        block(tail);
        if (end == 128) block(tail + 64);
        std::vector<uint8_t> out(20);
        for (int i = 0; i < 20; i++) out[i] = uint8_t(h[i / 4] >> (24 - (i % 4) * 8));
        return out;
    }

    // The test in docs/online-cores.md: from where the game is, one recorded frame of buttons for each frame run, players
    // after the last reading nothing. Before the middle frame the state is saved and loaded straight back. After every 120
    // frames, the SHA-1 of the state and of the console's memory (empty when the core has none), one after the other; and
    // last, the first check's state and memory themselves, for comparing byte by byte.
    std::vector<std::vector<uint8_t>> recorded(const std::vector<int32_t> &pads, int players) {
        std::vector<std::vector<uint8_t>> out;
        if (players < 1 || players > 4) return out;
        call([&] {
            const size_t frames = pads.size() / size_t(players * 5);
            auto state = [&] {
                std::vector<uint8_t> data(core.serialize_size());
                if (!data.empty() && !core.serialize(data.data(), data.size())) data.clear();
                return data;
            };
            const Pad *was = held;
            std::vector<std::vector<uint8_t>> first;
            sound.muted = true;
            held = frozen;
            for (size_t f = 0; f < frames; f++) {
                for (int port = 0; port < 4; port++) {
                    const int32_t *at = port < players ? &pads[(f * size_t(players) + size_t(port)) * 5] : nullptr;
                    frozen[port].buttons = at ? uint32_t(at[0]) : 0;
                    for (int i = 0; i < 4; i++) frozen[port].axes[i] = at ? int16_t(at[1 + i]) : int16_t(0);
                }
                if (f == frames / 2) {
                    const auto now = state();
                    if (!now.empty()) core.unserialize(now.data(), now.size());
                }
                core.run();
                played++;
                // Nothing here is shown, so nothing else holds an emulator that draws in 3D back: thousands of frames' drawing
                // would queue up, and on the CI's emulator, which draws in software, Android's own screens wait behind it until
                // Android takes the graphics to have hung.
                if (eglGetCurrentContext() != EGL_NO_CONTEXT) glFinish();
                if ((f + 1) % 120 == 0) {
                    const auto now = state();
                    const auto *memory = static_cast<const uint8_t *>(core.get_memory_data(RETRO_MEMORY_SYSTEM_RAM));
                    const size_t size = memory ? core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM) : 0;
                    if (first.empty()) { first.push_back(now); first.emplace_back(memory, memory + size); }
                    out.push_back(now.empty() ? std::vector<uint8_t>() : sha1(now.data(), now.size()));
                    out.push_back(size ? sha1(memory, size) : std::vector<uint8_t>());
                }
            }
            for (auto &one : first) out.push_back(std::move(one));
            held = was;
            sound.muted = false;
        });
        return out;
    }

    // Takes over a global reference, or none to play on alone.
    void enter(JavaVM *vm, jobject global) {
        bool taken = false;
        call([&] {
            room.reset();
            held = pads;
            taken = true;
            rewind.clear();
            if (!global) return;
            JNIEnv *env = nullptr;
            if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK && vm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
                taken = false;
                return;
            }
            attached = vm;
            room = std::make_unique<Room>(env, global);
            if (room->failed()) {
                room.reset();
                return;
            }
            for (Pad &seat : seats) empty(seat);
            held = seats;
            rumble[0][0] = rumble[0][1] = 0;
        });
        JNIEnv *env = nullptr;
        if (!taken && global && vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK) env->DeleteGlobalRef(global);
    }

    // For a room: states in memory, and a frame nobody sees or hears, with nothing pressed. Some emulators (Nintendo 64's)
    // play on to the next picture while they save or load, reading the buttons: nothing is pressed in that frame on either
    // device, so the host's game and its friends' stay the same whatever each player holds.
    std::vector<uint8_t> state() {
        std::vector<uint8_t> out;
        call([&] {
            stateNoInput = true;
            out.resize(core.serialize_size());
            if (out.empty() || !core.serialize(out.data(), out.size())) out.clear();
            stateNoInput = false;
        });
        return out;
    }

    bool state(const std::vector<uint8_t> &from) {
        bool ok = false;
        call([&] {
            stateNoInput = true;
            ok = !from.empty() && core.unserialize(from.data(), from.size());
            stateNoInput = false;
        });
        return ok;
    }

    // The link cable in (true) or out. False when this game's emulator has none. While it is in, no frame runs out of sight:
    // run-ahead's would send the game's bytes twice.
    bool link(bool on) {
        bool ok = false;
        call([&] {
            if (!core.link_cable || !loaded) return;
            cable::clear();
            ok = core.link_cable(on ? &cable::table : nullptr) && on;
            if (linked && !ok) LOG("the link cable is out");
            if (ok) LOG("the link cable is in");
            linked = ok;
        });
        return ok;
    }

    void quiet() {
        call([&] {
            for (Pad &pad : frozen) empty(pad);
            const Pad *was = held;
            const bool had = drawn;
            held = frozen;
            sound.muted = hidden = true;
            core.run();
            sound.muted = hidden = false;
            held = was;
            drawn = had;
        });
    }

    std::map<std::string, std::string> chosen() {
        std::map<std::string, std::string> out;
        call([&] { out = values; });
        return out;
    }

    void present(bool changed) {
        picture.recordAt = clock();
        picture.draw(frame, aspect, changed);
    }

private:
    // Keeps this moment for rewinding.
    void moment() {
        const size_t size = core.serialize_size();
        if (size > paceLargest) {
            rewindOff = 2;
            return rewind.clear();
        }
        spare.resize(size);
        if (!size || !core.serialize(spare.data(), size)) {
            if (++rewindMisses >= 8) {
                rewindOff = 2;
                rewind.clear();
            }
            return;
        }
        rewindMisses = 0;
        // A picture on the graphics chip is fetched only when it is needed.
        const bool fetch = frame.drawn3d && rewind.due();
        const Frame fetched = fetch ? picture.read(frame) : Frame{};
        rewind.add(spare, played, fetch ? fetched : frame, picture.turn, aspect);
    }

    // After every frame. A game that keeping them slows down does without.
    void keepMoment() {
        played++;
        if (!rewind.limit || rewindOff || ++sinceMoment < int(rewindEvery)) return;
        sinceMoment = 0;
        const double began = now();
        moment();
        if (frames < 120) return; // still loading
        if (now() - began > paceBudget / fps) rewindSlow++;
        else if (rewindSlow > 0) rewindSlow--;
        // Where moments may grow apart, three slow ones halve how often they are kept, until they are as far apart as allowed.
        const bool adaptive = paceMost > paceEvery;
        if (rewindSlow < (adaptive ? 3 : 8)) return;
        if (adaptive && rewindEvery < paceMost) {
            rewindEvery = std::min(paceMost, rewindEvery * 2);
            rewindSlow = 0;
            LOG("rewind: a moment every %u frames, keeping one took %.1f ms", rewindEvery, (now() - began) * 1000);
            return;
        }
        LOG("rewind off: keeping a moment took %.1f ms", (now() - began) * 1000);
        rewindOff = 1;
        rewind.clear();
    }

    // One frame with run-ahead, as RetroArch does with a single core: the real frame moves the game on with its sound,
    // its state is kept, the game runs on with the same buttons out of hearing, and that picture is the one shown.
    void runAhead() {
        const double began = now();
        core.run();
        const size_t size = core.serialize_size();
        if (kept.size() < size) kept.resize(size);
        if (!size || !core.serialize(kept.data(), size)) {
            if (++aheadMisses >= 30) stopAhead(4);
            return;
        }
        aheadMisses = 0;
        for (int port = 0; port < 4; port++) {
            frozen[port].buttons = pads[port].buttons.load();
            for (int i = 0; i < 4; i++) frozen[port].axes[i] = pads[port].axes[i].load();
        }
        sound.muted = hidden = true;
        held = frozen;
        for (int i = 0; i < ahead; i++) core.run();
        held = pads;
        sound.muted = hidden = false;
        if (!core.unserialize(kept.data(), size)) return stopAhead(3);
        // The first two seconds load the game; they don't count.
        if (frames < 120) return;
        if (now() - began > 1.0 / fps) aheadSlow++;
        else if (aheadSlow > 0) aheadSlow--;
        if (aheadSlow < 6) return;
        aheadSlow = 0;
        if (ahead > 1) {
            ahead--;
            aheadNews = 1;
        } else {
            stopAhead(2);
        }
    }

    static void empty(Pad &pad) {
        pad.buttons = 0;
        for (auto &axis : pad.axes) axis = 0;
    }

    // One pass in a room: a frame when everyone's buttons for it are here, and one more when this game is behind.
    // False when it has to wait.
    bool together() {
        for (int i = 0; i < 2; i++) {
            const int go = room->env->CallIntMethod(room->object, room->before);
            if (room->failed()) return alone();
            if (!go) return i > 0;
            room->env->CallVoidMethod(room->object, room->pads, room->seats);
            if (room->failed()) return alone();
            jint all[20];
            room->env->GetIntArrayRegion(room->seats, 0, 20, all);
            for (int port = 0; port < 4; port++) {
                seats[port].buttons = uint32_t(all[port * 5]);
                for (int axis = 0; axis < 4; axis++) seats[port].axes[axis] = int16_t(all[port * 5 + 1 + axis]);
            }
            core.run();
            frames++;
            room->env->CallVoidMethod(room->object, room->after);
            if (room->failed()) return alone();
            if (go < 2) break;
        }
        return true;
    }

    bool alone() {
        room.reset();
        held = pads;
        return false;
    }

    void stopAhead(int why) {
        ahead = aheadSlow = aheadMisses = 0;
        aheadNews = why;
    }

    // The battery save, written only when the game changed it.
    void flush() {
        const void *memory = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
        const size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
        if (!memory || !size || request.battery.empty()) return;
        if (battery.size() == size && !memcmp(battery.data(), memory, size)) return;
        std::vector<uint8_t> copy(size);
        memcpy(copy.data(), memory, size);
        if (writeWhole(request.battery, copy.data(), size)) battery = std::move(copy);
    }

    std::string load() {
        current = this;
        setpriority(PRIO_PROCESS, 0, -8); // this thread only, on Linux
        if (!core.open(request.core.c_str())) return "The emulator for this console could not be opened.";
        core.set_environment(environment);
        retro_system_info info{};
        core.get_system_info(&info);
        coreName = std::string(info.library_name ? info.library_name : "") + " " + (info.library_version ? info.library_version : "");
        // The last game's memory map points into a core that is gone: drop it before this core can give its own.
        kra_set_memory_map(nullptr);
        core.init();
        initialised = true;
        // After init, as RetroArch does: Mesen and Mesen-S only then have the objects these are kept in.
        core.set_video_refresh(video);
        core.set_audio_sample([](int16_t l, int16_t r) {
            const int16_t both[2] = {l, r};
            current->sound.push(both, 1);
        });
        core.set_audio_sample_batch([](const int16_t *data, size_t count) {
            current->sound.push(data, count);
            return count;
        });
        core.set_input_poll([] {});
        core.set_input_state(input);
        describe();
        retro_game_info game{};
        if (request.path.rfind("/kestrel-game/", 0) == 0) {
            // A disc: the emulator opens it, and the files beside it, through kestrel_open.
        } else if (request.data.empty() && request.path.rfind('/', 0) == 0 && access(request.path.c_str(), R_OK) == 0) {
            // A file the app laid out itself for an emulator that opens it with others beside it (an arcade game's ROM set
            // with its parent and BIOS sets, library/ArcadeSets.kt): opened where it is.
        } else if (info.need_fullpath && !inMemory) {
            // This emulator opens the file itself: it gets a copy, gone again when the game is closed.
            request.path = request.content + "/" + name + "." + extension;
            if (!writeWhole(request.path, request.data.data(), request.data.size())) return "There isn't enough free space to open this game.";
            copied = request.path;
            describe();
        } else {
            game.data = request.data.data();
            game.size = request.data.size();
        }
        game.path = request.path.c_str();
        if (!core.load_game(&game)) return refused();
        loaded = true;
        const auto chosen = request.options.find("kestrel_device");
        const unsigned device = chosen == request.options.end() ? RETRO_DEVICE_JOYPAD : unsigned(std::stoul(chosen->second));
        for (unsigned port = 0; port < 4; port++) devices[port] = 0;
        for (unsigned port = 0; port < (request.room ? 4 : 2); port++) {
            core.set_controller_port_device(port, device);
            devices[port] = device;
        }
        // A home computer's ports, each its own device (the Spectrum's joystick, second player's keys and keyboard):
        // "kestrel_ports" lists them from port 0, in libretro's numbers. Never in a room.
        const auto ports = request.options.find("kestrel_ports");
        if (ports != request.options.end() && !request.room) {
            unsigned port = 0;
            for (size_t at = 0; at <= ports->second.size() && port < 4; port++) {
                const size_t end = std::min(ports->second.find(',', at), ports->second.size());
                const unsigned long value = std::strtoul(ports->second.substr(at, end - at).c_str(), nullptr, 0);
                core.set_controller_port_device(port, unsigned(value));
                devices[port] = unsigned(value);
                at = end + 1;
            }
        }
        retro_system_av_info av{};
        core.get_system_av_info(&av);
        apply(av);
        if (uses3d) {
            said.clear();
            graphics.context_reset();
            drawing = true;
            // The 3DS emulator opens the game only now, and speaks only when it couldn't.
            if (request.core.find("azahar") != std::string::npos && !said.empty()) return refused();
        }
        // RetroAchievements; not in a room, where every device must play alike. A cartridge by its bytes when they are
        // here, else the copy an emulator that opens the file itself was given (as on the PC); a disc read where it is,
        // through kestrel_open (ra/kestrel_ra_discs.c), and hashed by rcheevos' own rules for its console.
        const unsigned console = raConsole.exchange(0);
        const bool disc = request.path.rfind("/kestrel-game/", 0) == 0;
        if (console && !request.room) {
            const auto memoryData = [](unsigned id) { return current ? current->core.get_memory_data(id) : nullptr; };
            const auto memorySize = [](unsigned id) { return current ? current->core.get_memory_size(id) : size_t(0); };
            const auto answer = [](int result, const char *message, void *) { raSay("game", result, message ? message : ""); };
            if (disc) {
                achieving = true;
                kra_load_game(console, request.path.c_str(), memoryData, memorySize, answer, nullptr);
            } else if (game.data && game.size) {
                achieving = true;
                kra_load_game_buffer(console, request.path.c_str(), static_cast<const uint8_t *>(game.data), game.size,
                    memoryData, memorySize, answer, nullptr);
            } else if (!copied.empty()) {
                achieving = true;
                kra_load_game(console, copied.c_str(), memoryData, memorySize, answer, nullptr);
            }
        }
        void *memory = core.get_memory_data(RETRO_MEMORY_SAVE_RAM);
        const size_t size = core.get_memory_size(RETRO_MEMORY_SAVE_RAM);
        if (memory && size) {
            std::vector<uint8_t> saved;
            if (readWhole(request.battery, saved)) memcpy(memory, saved.data(), std::min(size, saved.size()));
            battery.resize(size);
            memcpy(battery.data(), memory, size);
        }
        LOG("started %s at %.3f fps, %.0f Hz", coreName.c_str(), fps, av.timing.sample_rate);
        return "";
    }

    // Why the game didn't start, as far as the emulator says.
    std::string refused() const {
        // The experimental consoles' emulators say why in words of their own: the device, the keys, the firmware or the file.
        if ((request.core.find("eden") != std::string::npos || request.core.find("eglantine") != std::string::npos) && !said.empty())
            return said.back() == '.' ? said : said + ".";
        if (said.find("crypted") != std::string::npos) return "This game is encrypted, the way it left the console, and can't be opened like that. A decrypted copy can.";
        if (said.find("GBA Virtual Console") != std::string::npos) return "This is a Game Boy Advance game packed for the 3DS, which the 3DS emulator can't play.";
        // The 3DS emulator says why in plain words of its own (cores/patches/azahar-0005): a .cia installer, an update or
        // DLC instead of the game, a damaged file, a New 3DS game, its graphics.
        if (request.core.find("azahar") != std::string::npos && !said.empty()) return said;
        return "This game could not be started. The file may be damaged or incomplete.";
    }

    void describe() {
        const std::string &path = request.path;
        const size_t slash = path.rfind('/'), dot = path.rfind('.');
        const size_t first = slash == std::string::npos ? 0 : slash + 1;
        const bool dotted = dot != std::string::npos && dot >= first;
        folder = path.substr(0, first ? first - 1 : 0);
        name = path.substr(first, dotted ? dot - first : std::string::npos);
        extension = dotted ? path.substr(dot + 1) : "";
        extended = {};
        extended.full_path = path.c_str();
        extended.dir = folder.c_str();
        extended.name = name.c_str();
        extended.ext = extension.c_str();
        extended.data = request.data.data();
        extended.size = request.data.size();
        extended.persistent_data = true;
    }

    void apply(const retro_system_av_info &av) {
        // The 3DS emulator moves its screens about while it draws: the picture has room for every arrangement from the start.
        const bool moving = request.core.find("azahar") != std::string::npos;
        if (uses3d) picture.makeTarget(std::max(av.geometry.max_width, moving ? 1920u : 0u), std::max(av.geometry.max_height, moving ? 1440u : 0u));
        geometry(av.geometry);
        fps = av.timing.fps > 1 ? av.timing.fps : 60;
        picture.rate(shownRate());
        sound.open(av.timing.sample_rate);
    }

    void geometry(const retro_game_geometry &g) {
        aspect = g.aspect_ratio > 0 ? g.aspect_ratio : (g.base_height ? double(g.base_width) / g.base_height : 4.0 / 3.0);
    }

    void loop() {
        double next = now();
        while (true) {
            {
                std::unique_lock<std::mutex> hold(lock);
                while (true) {
                    while (!work.empty()) {
                        auto job = std::move(work.front());
                        work.erase(work.begin());
                        hold.unlock();
                        job();
                        hold.lock();
                        finished++;
                        answered.notify_all();
                    }
                    if (quitting || running) break;
                    if (!flushed) {
                        hold.unlock();
                        flush();
                        // MAME keeps an arcade game's NVRAM to itself until the game closes: paused, it is written now,
                        // so an app the system ends in the background keeps it.
                        if (core.nvram_flush) core.nvram_flush();
                        flushed = true;
                        hold.lock();
                        continue;
                    }
                    // RetroAchievements keeps its connection while the game is paused.
                    if (achieving) {
                        if (wake.wait_for(hold, std::chrono::seconds(1)) == std::cv_status::timeout) {
                            hold.unlock();
                            kra_idle();
                            hold.lock();
                        }
                    } else {
                        wake.wait(hold);
                    }
                    next = now();
                }
                if (quitting) break;
            }
            flushed = false;
            sound.recover();
            drawn = false;
            const float pace = room ? 1.0f : std::max(0.1f, speed.load());
            if (room) {
                if (!together()) {
                    // Nothing here blocks for long, so leaving and the menu still answer at once.
                    std::unique_lock<std::mutex> hold(lock);
                    wake.wait_for(hold, std::chrono::milliseconds(2), [&] { return quitting || !work.empty(); });
                    next = std::max(next, now() - 1.0 / fps);
                    continue;
                }
            } else {
                keyboardFrame();
                if (ahead > 0 && pace < 1.01f && !linked) runAhead(); else core.run();
                if (!memoryWrites.empty()) writeCheats();
                if (achieving) kra_do_frame();
                frames++;
                keepMoment();
            }
            next += 1.0 / (fps * pace);
            const double time = now();
            // Running fast, the screen only needs its own rate. And when the screen can't keep up, pictures are left
            // out, down to ten a second, before the game or its sound slows.
            const bool late = time > next + 0.03;
            // Battery saver: every other picture of a 50 or 60 a second game.
            const double gap = late ? 0.1 : pace > 1.01f ? 1.0 / 70 : capped.load(std::memory_order_relaxed) && fps > 40 ? 0.025 : 0.0;
            if (drawn && time - shown > gap) {
                picture.behind = late;
                present(true);
                presented++;
                shown = now();
            }
            if (frames % 300 == 0) flush();
            const double wait = next - now();
            if (wait > 0) {
                const timespec t{time_t(next), long((next - std::floor(next)) * 1e9)};
                clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, &t, nullptr);
            } else if (wait < -0.4) {
                next = now();
            }
        }
        flush();
    }

    void unload() {
        sound.close();
        if (drawing && graphics.context_destroy) graphics.context_destroy();
        room.reset();
        if (attached) attached->DetachCurrentThread();
        if (achieving) kra_unload_game();
        achieving = false;
        if (loaded) core.unload_game();
        if (initialised) core.deinit();
        if (!copied.empty()) remove(copied.c_str());
        picture.close();
        {
            std::lock_guard<std::mutex> hold(lock);
            alive = false;
        }
        answered.notify_all();
    }

    static void video(const void *data, unsigned width, unsigned height, size_t pitch) {
        Host &h = *current;
        if (!data || !width || !height) return; // the same picture as last time
        h.drawn = true;
        Frame &f = h.frame;
        f.width = width;
        f.height = height;
        f.drawn3d = data == RETRO_HW_FRAME_BUFFER_VALID;
        if (f.drawn3d) return;
        f.wide = h.format == RETRO_PIXEL_FORMAT_XRGB8888;
        const size_t row = size_t(width) * (f.wide ? 4 : 2);
        f.pixels.resize(row * height);
        for (unsigned y = 0; y < height; y++) {
            const uint8_t *from = static_cast<const uint8_t *>(data) + y * pitch;
            uint8_t *to = f.pixels.data() + y * row;
            if (h.format == RETRO_PIXEL_FORMAT_0RGB1555) {
                const auto *a = reinterpret_cast<const uint16_t *>(from);
                auto *b = reinterpret_cast<uint16_t *>(to);
                for (unsigned x = 0; x < width; x++)
                    b[x] = uint16_t(((a[x] & 0x7FE0) << 1) | ((a[x] >> 4) & 0x20) | (a[x] & 0x1F));
            } else {
                memcpy(to, from, row);
            }
        }
    }

    static int16_t input(unsigned port, unsigned device, unsigned index, unsigned id) {
        if (port >= 4 || current->stateNoInput) return 0;
        const Pad &pad = current->held[port];
        switch (device & RETRO_DEVICE_MASK) {
            case RETRO_DEVICE_JOYPAD: {
                const uint32_t buttons = pad.buttons.load(std::memory_order_relaxed);
                if (id == RETRO_DEVICE_ID_JOYPAD_MASK) return int16_t(buttons & 0xFFFF);
                // 16 to 27: the keypad of the consoles that have one (docs/online-cores.md, section 3).
                return id < 32 ? int16_t((buttons >> id) & 1) : int16_t(0);
            }
            case RETRO_DEVICE_ANALOG:
                if (index == RETRO_DEVICE_INDEX_ANALOG_BUTTON) {
                    // How far a trigger is pressed (the GameCube's): bits 16 to 23 and 24 to 31, 0 to 255 (docs/online-cores.md, section 3).
                    if (id != RETRO_DEVICE_ID_JOYPAD_L2 && id != RETRO_DEVICE_ID_JOYPAD_R2) return 0;
                    const uint32_t depth = (pad.buttons.load(std::memory_order_relaxed) >> (id == RETRO_DEVICE_ID_JOYPAD_L2 ? 16 : 24)) & 255;
                    return depth == 255 ? int16_t(32767) : int16_t(depth * 128);
                }
                return index < 2 && id < 2 ? pad.axes[index * 2 + id].load(std::memory_order_relaxed) : int16_t(0);
            case RETRO_DEVICE_KEYBOARD:
                // A computer's keyboard, as it stood at the start of this frame. Not in a room: keys aren't sent to friends.
                // Port 0, or a port given the keyboard as its device: the Spectrum's and the ZX81's are read there (kestrel_ports).
                if (current->room || id >= Host::KEYS || (port && (devices[port] & RETRO_DEVICE_MASK) != RETRO_DEVICE_KEYBOARD)) return 0;
                return int16_t((current->keysFrame[id >> 6] >> (id & 63)) & 1);
            case RETRO_DEVICE_POINTER:
                if (port || index || current->room) return 0;
                switch (id) {
                    case RETRO_DEVICE_ID_POINTER_X: return current->pointX;
                    case RETRO_DEVICE_ID_POINTER_Y: return current->pointY;
                    case RETRO_DEVICE_ID_POINTER_PRESSED:
                    case RETRO_DEVICE_ID_POINTER_COUNT: return current->pointing;
                    default: return 0;
                }
            default: return 0;
        }
    }

    static void log(retro_log_level level, const char *format, ...) {
        va_list list;
        // The shared log keeps INFO and above; the debug lines some emulators write every frame are left out.
        if (level >= RETRO_LOG_INFO) {
            va_start(list, format);
            ring::vline(level >= RETRO_LOG_ERROR ? "core E" : level >= RETRO_LOG_WARN ? "core W" : "core I", format, list);
            va_end(list);
        }
        // Android's own log: warnings and errors. The self-test asks for everything, to see how far an emulator got.
        if (level < RETRO_LOG_WARN && !getenv("KESTREL_CORE_LOG_ALL")) return;
        va_start(list, format);
        __android_log_vprint(ANDROID_LOG_WARN, "kestrel-core", format, list);
        va_end(list);
    }

    static bool environment(unsigned command, void *data) {
        Host &h = *current;
        switch (command) {
            case RETRO_ENVIRONMENT_GET_SYSTEM_DIRECTORY: *static_cast<const char **>(data) = h.request.system.c_str(); return true;
            case RETRO_ENVIRONMENT_GET_SAVE_DIRECTORY: *static_cast<const char **>(data) = h.request.saves.c_str(); return true;
            case RETRO_ENVIRONMENT_SET_PIXEL_FORMAT: h.format = *static_cast<const retro_pixel_format *>(data); return true;
            case RETRO_ENVIRONMENT_GET_RUMBLE_INTERFACE:
                static_cast<retro_rumble_interface *>(data)->set_rumble_state = [](unsigned port, retro_rumble_effect motor, uint16_t strength) {
                    if (port >= 4 || current->hidden) return false;
                    current->rumble[port][motor == RETRO_RUMBLE_STRONG ? 0 : 1] = uint8_t(strength >> 8);
                    return true;
                };
                return true;
            case RETRO_ENVIRONMENT_SET_MEMORY_MAPS:
                // Where the game's memory is, for RetroAchievements.
                kra_set_memory_map(static_cast<const retro_memory_map *>(data));
                return true;
            case RETRO_ENVIRONMENT_GET_SENSOR_INTERFACE: {
                auto *sensors = static_cast<retro_sensor_interface *>(data);
                if (h.request.core.find("dolphin") != std::string::npos) {
                    // The Wii, as on the iPhone: a port has sensors only while its Remote moves by them (WiiMotion.kt).
                    // Without, Dolphin leaves the Remote at rest and tilts it with a stick (the left one held sideways,
                    // the right one with the Nunchuk). Dolphin asks again each time a port's controller is set.
                    sensors->set_sensor_state = [](unsigned port, retro_sensor_action action, unsigned) {
                        if (action != RETRO_SENSOR_ACCELEROMETER_ENABLE && action != RETRO_SENSOR_GYROSCOPE_ENABLE) return true;
                        return port < 4 && ((moving.load() >> port) & 1u) != 0;
                    };
                    sensors->get_sensor_input = [](unsigned port, unsigned id) -> float {
                        if (port >= 4 || id >= 6 || ((moving.load(std::memory_order_relaxed) >> port) & 1u) == 0) return 0.0f;
                        sensorReads.fetch_add(1, std::memory_order_relaxed);
                        return motion[port][id].load(std::memory_order_relaxed);
                    };
                    return true;
                }
                // The device's tilt and turn (the 3DS's motion sensor), already in the console's axes (Motion.kt).
                sensors->set_sensor_state = [](unsigned, retro_sensor_action, unsigned) { return true; };
                sensors->get_sensor_input = [](unsigned port, unsigned id) -> float {
                    return port == 0 && id < 6 ? motion[0][id].load(std::memory_order_relaxed) : 0.0f;
                };
                return true;
            }
            case RETRO_ENVIRONMENT_GET_CAN_DUPE: *static_cast<bool *>(data) = true; return true;
            case RETRO_ENVIRONMENT_GET_LOG_INTERFACE: static_cast<retro_log_callback *>(data)->log = log; return true;
            case RETRO_ENVIRONMENT_GET_LANGUAGE: *static_cast<unsigned *>(data) = RETRO_LANGUAGE_ENGLISH; return true;
            // The name a core is given, only while the app sets one (emulation/CommunityOnline.kt): the PSP's nickname
            // for ad hoc play, or the id melonDS DS makes the DS's Wi-Fi address from. Otherwise none, as before.
            case RETRO_ENVIRONMENT_GET_USERNAME: {
                const char *name = getenv("KESTREL_USERNAME");
                if (!name || !*name || !data) return false;
                *static_cast<const char **>(data) = name;
                return true;
            }
            case RETRO_ENVIRONMENT_GET_INPUT_BITMASKS: return true;
            case RETRO_ENVIRONMENT_GET_CORE_OPTIONS_VERSION: *static_cast<unsigned *>(data) = 0; return true;
            case RETRO_ENVIRONMENT_SET_VARIABLES: {
                // "Name; first|second|third": the first choice is the default.
                for (auto *item = static_cast<const retro_variable *>(data); item && item->key; item++) {
                    const std::string text = item->value ? item->value : "";
                    size_t from = text.find(';');
                    if (from == std::string::npos) continue;
                    from = text.find_first_not_of(' ', from + 1);
                    if (from == std::string::npos) continue;
                    const size_t bar = text.find('|', from);
                    h.values[item->key] = text.substr(from, bar == std::string::npos ? bar : bar - from);
                }
                for (auto &chosen : h.request.options) h.values[chosen.first] = chosen.second;
                return true;
            }
            case RETRO_ENVIRONMENT_GET_VARIABLE: {
                auto *item = static_cast<retro_variable *>(data);
                if (!item || !item->key) return false;
                auto found = h.values.find(item->key);
                item->value = found == h.values.end() ? nullptr : found->second.c_str();
                return item->value != nullptr;
            }
            case RETRO_ENVIRONMENT_GET_VARIABLE_UPDATE: *static_cast<bool *>(data) = h.changed; h.changed = false; return true;
            case RETRO_ENVIRONMENT_SET_GEOMETRY: h.geometry(*static_cast<const retro_game_geometry *>(data)); return true;
            case RETRO_ENVIRONMENT_SET_SYSTEM_AV_INFO: h.apply(*static_cast<const retro_system_av_info *>(data)); return true;
            case RETRO_ENVIRONMENT_GET_AUDIO_VIDEO_ENABLE: if (data) *static_cast<int *>(data) = 3; return true;
            case RETRO_ENVIRONMENT_GET_FASTFORWARDING: *static_cast<bool *>(data) = !h.room && h.speed > 1.01f; return true;
            // The game is handed over in memory whenever the core can take it that way, so nothing is copied to storage.
            case RETRO_ENVIRONMENT_SET_CONTENT_INFO_OVERRIDE: {
                const size_t dot = h.request.path.rfind('.');
                const std::string mine = "|" + (dot == std::string::npos ? "" : h.request.path.substr(dot + 1)) + "|";
                for (auto *item = static_cast<const retro_system_content_info_override *>(data); item && item->extensions; item++)
                    if (("|" + std::string(item->extensions) + "|").find(mine) != std::string::npos) h.inMemory = !item->need_fullpath;
                return true;
            }
            // Every context here shares its pictures with the others of its family, the emulator's own included.
            case RETRO_ENVIRONMENT_SET_HW_SHARED_CONTEXT: return true;
            case RETRO_ENVIRONMENT_GET_PREFERRED_HW_RENDER: *static_cast<unsigned *>(data) = RETRO_HW_CONTEXT_OPENGLES3; return true;
            case RETRO_ENVIRONMENT_SET_HW_RENDER: {
                auto *wanted = static_cast<retro_hw_render_callback *>(data);
                int major = 3, minor = 0;
                if (wanted->context_type == RETRO_HW_CONTEXT_OPENGLES_VERSION) { major = int(wanted->version_major); minor = int(wanted->version_minor); }
                else if (wanted->context_type != RETRO_HW_CONTEXT_OPENGLES3 && wanted->context_type != RETRO_HW_CONTEXT_OPENGLES2) return false;
                if (!h.uses3d && !h.picture.offer(major, minor)) return false;
                wanted->get_current_framebuffer = [] { return uintptr_t(current->picture.target); };
                wanted->get_proc_address = [](const char *name) { return reinterpret_cast<retro_proc_address_t>(eglGetProcAddress(name)); };
                h.graphics = *wanted;
                h.picture.upward = wanted->bottom_left_origin;
                h.uses3d = true;
                return true;
            }
            case RETRO_ENVIRONMENT_SHUTDOWN: LOG("the emulator gave up on this game"); h.aheadNews = 5; return true;
            case RETRO_ENVIRONMENT_SET_ROTATION: h.picture.turn = int(*static_cast<const unsigned *>(data) & 3); return true;
            case RETRO_ENVIRONMENT_GET_GAME_INFO_EXT:
                if (data) *static_cast<const retro_game_info_ext **>(data) = &h.extended;
                return true;
            case RETRO_ENVIRONMENT_SET_CONTROLLER_INFO:
            case RETRO_ENVIRONMENT_SET_INPUT_DESCRIPTORS:
            case RETRO_ENVIRONMENT_SET_PERFORMANCE_LEVEL:
            case RETRO_ENVIRONMENT_SET_SUPPORT_NO_GAME:
            case RETRO_ENVIRONMENT_SET_SUPPORT_ACHIEVEMENTS:
            case RETRO_ENVIRONMENT_SET_SERIALIZATION_QUIRKS:
            case RETRO_ENVIRONMENT_SET_SUBSYSTEM_INFO:
                return true;
            case RETRO_ENVIRONMENT_SET_KEYBOARD_CALLBACK:
                h.keyboard = data ? static_cast<const retro_keyboard_callback *>(data)->callback : nullptr;
                return true;
            case RETRO_ENVIRONMENT_GET_DISK_CONTROL_INTERFACE_VERSION:
                if (data) *static_cast<unsigned *>(data) = 1;
                return true;
            case RETRO_ENVIRONMENT_SET_DISK_CONTROL_INTERFACE:
                h.disks = {};
                if (data) memcpy(&h.disks, data, sizeof(retro_disk_control_callback));
                return true;
            case RETRO_ENVIRONMENT_SET_DISK_CONTROL_EXT_INTERFACE:
                h.disks = data ? *static_cast<const retro_disk_control_ext_callback *>(data) : retro_disk_control_ext_callback{};
                return true;
            case RETRO_ENVIRONMENT_SET_MESSAGE:
                if (auto *message = static_cast<const retro_message *>(data); message && message->msg) {
                    h.said = message->msg;
                    LOG("the emulator says: %s", message->msg);
                }
                return true;
            default: return false;
        }
    }

    Request request;
    std::map<std::string, std::string> values;
    std::string folder, name, extension, problem, copied;
    std::string said;     // the last thing the emulator had to say
    bool changed = false; // an option, since the emulator last asked
    retro_game_info_ext extended{};
    retro_pixel_format format = RETRO_PIXEL_FORMAT_0RGB1555;
    std::vector<uint8_t> battery, kept, spare;
    Rewind rewind;
    uint64_t played = 0; // frames of the game as it stands: goes back with it
    int rewindOff = 0, rewindSlow = 0, rewindMisses = 0, sinceMoment = 0;
    unsigned paceEvery = Rewind::Every, paceMost = Rewind::Every, rewindEvery = Rewind::Every;
    double paceBudget = 0.6;           // of a frame
    size_t paceLargest = Rewind::Largest;
    Pad frozen[4];       // the buttons as they were, for the frames run ahead of the game

    // A home computer's keyboard (RETROK codes), from the on-screen one and a real one. The emulators read it two ways:
    // by asking every frame (blueMSX), or by the events of a callback they register, both served on this thread at the
    // start of each frame. A key pressed and let go within one frame still counts as down for that frame.
    static constexpr unsigned KEYS = 512;
    std::atomic<uint64_t> keysHeld[KEYS / 64]{}, keysPressed[KEYS / 64]{};
    uint64_t keysFrame[KEYS / 64]{};
    std::mutex keyLock;
    std::vector<std::pair<unsigned, bool>> keyEvents;
    retro_keyboard_event_t keyboard = nullptr;

public:
    // From any thread.
    void key(unsigned code, bool down) {
        if (!code || code >= KEYS) return;
        const uint64_t bit = uint64_t(1) << (code & 63);
        const bool was = keysHeld[code >> 6].load() & bit;
        if (was == down) return;
        if (down) {
            keysHeld[code >> 6].fetch_or(bit);
            keysPressed[code >> 6].fetch_or(bit);
        } else {
            keysHeld[code >> 6].fetch_and(~bit);
        }
        std::lock_guard<std::mutex> hold(keyLock);
        if (keyEvents.size() < 256) keyEvents.emplace_back(code, down);
    }

private:
    bool keyDown(unsigned code) const { return (keysHeld[code >> 6].load() >> (code & 63)) & 1; }

    void keyboardFrame() {
        for (unsigned i = 0; i < KEYS / 64; i++) keysFrame[i] = keysHeld[i].load() | keysPressed[i].exchange(0);
        std::vector<std::pair<unsigned, bool>> events;
        {
            std::lock_guard<std::mutex> hold(keyLock);
            events.swap(keyEvents);
        }
        if (!keyboard) return;
        for (const auto &[code, down] : events) {
            const uint16_t mods = uint16_t((keyDown(RETROK_LSHIFT) || keyDown(RETROK_RSHIFT) ? RETROKMOD_SHIFT : 0) |
                (keyDown(RETROK_LCTRL) || keyDown(RETROK_RCTRL) ? RETROKMOD_CTRL : 0) | (keyDown(RETROK_LALT) || keyDown(RETROK_RALT) ? RETROKMOD_ALT : 0));
            uint32_t character = code >= 32 && code < 127 ? code : 0;
            if (character >= 'a' && character <= 'z' && (mods & RETROKMOD_SHIFT)) character -= 32;
            keyboard(down, code, character, mods);
        }
    }
    bool hidden = false; // one of those frames is running
    bool stateNoInput = false; // a room's state is being taken or loaded: nothing is pressed
    bool linked = false; // the link cable is in
    std::unique_ptr<Room> room;
    JavaVM *attached = nullptr;
    Pad seats[4];             // everyone's buttons, as the room decided them
    const Pad *held = pads;   // the buttons the game reads
    retro_hw_render_callback graphics{};
    bool uses3d = false, drawing = false;
    bool inMemory = false, initialised = false, loaded = false, drawn = false, flushed = true;
    bool achieving = false;         // RetroAchievements is watching this game's memory
    double shown = 0;

    std::thread thread;
    std::mutex lock;
    std::condition_variable wake, answered;
    std::vector<std::function<void()>> work;
    uint64_t issued = 0, finished = 0;
    bool ready = false, running = false, quitting = false, alive = false;
};

Host *Host::current = nullptr;

// The game being played. Callers hold their own reference, so a screen that goes away while a game closes on another
// thread still has something safe to talk to.
std::shared_ptr<Host> playing;
std::mutex gate;

std::shared_ptr<Host> game() {
    std::lock_guard<std::mutex> hold(gate);
    return playing;
}

std::shared_ptr<Host> swap(std::shared_ptr<Host> next) {
    std::lock_guard<std::mutex> hold(gate);
    std::swap(playing, next);
    return next;
}

std::string text(JNIEnv *env, jstring value) {
    if (!value) return "";
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result = chars;
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

} // namespace

JavaVM *machine = nullptr;
jclass native = nullptr;
jmethodID openFile = nullptr;

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    machine = vm;
    jclass found = env->FindClass("com/samgoldsteinm/kestrellab/emulation/GameFiles");
    if (!found) return JNI_ERR;
    native = static_cast<jclass>(env->NewGlobalRef(found));
    openFile = env->GetStaticMethodID(native, "open", "(Ljava/lang/String;)I");
    return openFile ? JNI_VERSION_1_6 : JNI_ERR;
}

// cores/files.c asks for one of the game's files by name, from whichever thread the emulator reads on. -1: not there.
extern "C" JNIEXPORT int kestrel_open(const char *name) {
    JNIEnv *env = nullptr;
    const bool known = machine->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK;
    if (!known && machine->AttachCurrentThread(&env, nullptr) != JNI_OK) return -1;
    jstring text = env->NewStringUTF(name);
    jint file = text ? env->CallStaticIntMethod(native, openFile, text) : -1;
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        file = -1;
    }
    if (text) env->DeleteLocalRef(text);
    if (!known) machine->DetachCurrentThread();
    return file;
}

// ---- RetroAchievements: rcheevos does the work, Kotlin's emulation/Achievements.kt the networking and the pop-ups ------

namespace {
jclass achievements = nullptr;
jmethodID raHttp = nullptr, raEvent = nullptr, raResult = nullptr, raEntries = nullptr;

// Calls into Kotlin from whichever thread rcheevos is on.
template <typename F> void inKotlin(F f) {
    if (!achievements) return;
    JNIEnv *env = nullptr;
    const bool known = machine->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) == JNI_OK;
    if (!known && machine->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
    f(env);
    if (env->ExceptionCheck()) env->ExceptionClear();
    if (!known) machine->DetachCurrentThread();
}

jstring text(JNIEnv *env, const char *s) { return env->NewStringUTF(s ? s : ""); }
} // namespace

static void raSay(const char *kind, int result, const char *message) {
    inKotlin([&](JNIEnv *env) {
        jstring k = text(env, kind), m = text(env, message);
        env->CallStaticVoidMethod(achievements, raResult, k, jint(result), m);
        env->DeleteLocalRef(k);
        env->DeleteLocalRef(m);
    });
}

// Kotlin's emulation/Native.kt. Session keeps start and stop from overlapping each other.
#define JNI(type, name) extern "C" JNIEXPORT type JNICALL Java_com_samgoldsteinm_kestrellab_emulation_Native_##name

JNI(void, raInit)(JNIEnv *env, jobject) {
    if (!achievements) {
        jclass found = env->FindClass("com/samgoldsteinm/kestrellab/emulation/Achievements");
        if (!found) { env->ExceptionClear(); return; }
        achievements = static_cast<jclass>(env->NewGlobalRef(found));
        raHttp = env->GetStaticMethodID(achievements, "http", "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;J)V");
        raEvent = env->GetStaticMethodID(achievements, "event", "(IILjava/lang/String;Ljava/lang/String;Ljava/lang/String;I)V");
        raResult = env->GetStaticMethodID(achievements, "result", "(Ljava/lang/String;ILjava/lang/String;)V");
        raEntries = env->GetStaticMethodID(achievements, "entries", "(IILjava/lang/String;Ljava/lang/String;I)V");
        if (!raHttp || !raEvent || !raResult || !raEntries) { env->ExceptionClear(); achievements = nullptr; return; }
    }
    kra_init(
        [](const char *url, const char *post, const char *type, void *request) {
            inKotlin([&](JNIEnv *env) {
                jstring u = text(env, url), p = post ? text(env, post) : nullptr, t = type ? text(env, type) : nullptr;
                env->CallStaticVoidMethod(achievements, raHttp, u, p, t, jlong(reinterpret_cast<intptr_t>(request)));
                env->DeleteLocalRef(u);
                if (p) env->DeleteLocalRef(p);
                if (t) env->DeleteLocalRef(t);
            });
        },
        [](uint32_t kind, uint32_t id, const char *title, const char *detail, const char *badge, uint32_t points) {
            inKotlin([&](JNIEnv *env) {
                jstring a = text(env, title), b = text(env, detail), c = text(env, badge);
                env->CallStaticVoidMethod(achievements, raEvent, jint(kind), jint(id), a, b, c, jint(points));
                env->DeleteLocalRef(a);
                env->DeleteLocalRef(b);
                env->DeleteLocalRef(c);
            });
        });
}
JNI(void, raDone)(JNIEnv *env, jobject, jlong request, jbyteArray body, jint status) {
    std::vector<char> bytes;
    if (body) {
        bytes.resize(size_t(env->GetArrayLength(body)));
        env->GetByteArrayRegion(body, 0, jsize(bytes.size()), reinterpret_cast<jbyte *>(bytes.data()));
    }
    bytes.push_back(0);
    kra_http_done(reinterpret_cast<void *>(intptr_t(request)), body ? bytes.data() : nullptr, bytes.size() - 1, status);
}
JNI(void, raLogin)(JNIEnv *env, jobject, jstring user, jstring secret, jboolean token) {
    const char *u = env->GetStringUTFChars(user, nullptr), *s = env->GetStringUTFChars(secret, nullptr);
    auto done = [](int result, const char *message, void *) { raSay("login", result, message ? message : ""); };
    if (token) kra_login_token(u, s, done, nullptr); else kra_login_password(u, s, done, nullptr);
    env->ReleaseStringUTFChars(user, u);
    env->ReleaseStringUTFChars(secret, s);
}
JNI(void, raLogout)(JNIEnv *, jobject) { kra_logout(); }
// The signed-in player: user, display name, token and points, one a line; empty when no one is.
JNI(jstring, raUser)(JNIEnv *env, jobject) {
    char user[128], display[128], token[128];
    uint32_t score = 0;
    if (!kra_user(user, sizeof user, display, sizeof display, token, sizeof token, &score)) return env->NewStringUTF("");
    return env->NewStringUTF((std::string(user) + "\n" + display + "\n" + token + "\n" + std::to_string(score)).c_str());
}
JNI(void, raGame)(JNIEnv *, jobject, jint console) { raConsole = unsigned(console); }
// rcheevos' part of the User-Agent ("rcheevos/12.5"), which RetroAchievements asks clients to send.
JNI(jstring, raUserAgentClause)(JNIEnv *env, jobject) {
    char clause[64] = {};
    kra_user_agent_clause(clause, sizeof clause);
    return env->NewStringUTF(clause);
}
// The game's achievements, one a line: id, points, unlocked, title, description, badge, progress; tabs between.
JNI(jstring, raList)(JNIEnv *env, jobject) {
    static kra_achievement list[512];
    const int count = std::min(kra_achievements(list, 512), 512);
    std::string out;
    uint32_t id = 0;
    char title[256] = "";
    if (kra_game(&id, title, sizeof title)) out = std::string(title) + "\n";
    auto clean = [](const char *s) { std::string t(s); for (char &c : t) if (c == '\t' || c == '\n') c = ' '; return t; };
    for (int i = 0; i < count; i++) {
        const kra_achievement &a = list[i];
        out += std::to_string(a.id) + "\t" + std::to_string(a.points) + "\t" + (a.unlocked ? "1" : "0") + "\t" + clean(a.title) + "\t" +
            clean(a.description) + "\t" + clean(a.unlocked ? a.badge_url : a.locked_badge_url) + "\t" + clean(a.progress) + "\n";
    }
    return env->NewStringUTF(out.c_str());
}

// The game's leaderboards, one a line: id, lower is better (1 or 0), title, description; tabs between.
JNI(jstring, raLeaderboards)(JNIEnv *env, jobject) {
    static kra_leaderboard list[256];
    const int count = std::min(kra_leaderboards(list, 256), 256);
    auto clean = [](const char *s) { std::string t(s); for (char &c : t) if (c == '\t' || c == '\n') c = ' '; return t; };
    std::string out;
    for (int i = 0; i < count; i++)
        out += std::to_string(list[i].id) + "\t" + (list[i].lower_is_better ? "1" : "0") + "\t" + clean(list[i].title) + "\t" + clean(list[i].description) + "\n";
    return env->NewStringUTF(out.c_str());
}
// One leaderboard's entries from the server: the top `count`, or `count` around the player. The answer comes to
// Achievements.entries, on the thread that finished the request: its rows are rank, the player's own (1 or 0), name and
// score, tabs between.
JNI(void, raFetch)(JNIEnv *, jobject, jint board, jboolean around, jint count) {
    kra_fetch_leaderboard(uint32_t(board), around ? 1 : 0, uint32_t(count),
        [](int result, const char *message, const kra_leaderboard_entry *entries, int found, int total, void *context) {
            auto clean = [](const char *s) { std::string t(s); for (char &c : t) if (c == '\t' || c == '\n') c = ' '; return t; };
            std::string rows;
            for (int i = 0; i < found; i++)
                rows += std::to_string(entries[i].rank) + "\t" + (entries[i].is_user ? "1" : "0") + "\t" + clean(entries[i].user) + "\t" + clean(entries[i].score) + "\n";
            const jint board = jint(intptr_t(context));
            inKotlin([&](JNIEnv *env) {
                jstring m = text(env, message), r = text(env, rows.c_str());
                env->CallStaticVoidMethod(achievements, raEntries, board, jint(result), m, r, jint(total));
                env->DeleteLocalRef(m);
                env->DeleteLocalRef(r);
            });
        }, reinterpret_cast<void *>(intptr_t(board)));
}

// How many of the picture's shaders the graphics driver refused (the self-test asks).
JNI(jint, shaderProblems)(JNIEnv *, jobject) { return shaderProblems.load(); }

// The PS Vita emulator installs the player's own firmware or font package (.PUP) into <system>/Vita3K/fs: 0 when done.
JNI(jint, installVitaPup)(JNIEnv *env, jobject, jstring pup, jstring system) {
    void *core = dlopen("libvita3k_libretro.so", RTLD_NOW | RTLD_LOCAL);
    if (!core) {
        LOG("dlopen libvita3k_libretro.so: %s", dlerror());
        return -1;
    }
    using Install = int (*)(const char *, const char *);
    const auto install = reinterpret_cast<Install>(dlsym(core, "kestrel_vita3k_install_pup"));
    const int done = install ? install(text(env, pup).c_str(), text(env, system).c_str()) : -1;
    dlclose(core);
    return done;
}

// A 3DS game's update or DLC: Azahar's own installer puts a decrypted .cia into the game's SD card (cores/patches/
// azahar-0007). -1 when the emulator can't be opened; otherwise its InstallStatus (0 done, 4 not one, 5 encrypted).
// The library stays loaded, as every core does once opened. `progress` gets step(done, total).
JNI(jint, installAzaharCia)(JNIEnv *env, jobject, jstring user, jstring cia, jobject progress) {
    void *core = dlopen("libazahar_libretro.so", RTLD_NOW | RTLD_LOCAL);
    if (!core) {
        LOG("dlopen libazahar_libretro.so: %s", dlerror());
        return -1;
    }
    using Install = int (*)(const char *, const char *, void (*)(void *, uint64_t, uint64_t), void *);
    const auto install = reinterpret_cast<Install>(dlsym(core, "kestrel_azahar_install_cia"));
    if (!install) return -1;
    struct Report { JNIEnv *env; jobject target; jmethodID step; } report{env, progress, nullptr};
    if (progress) report.step = env->GetMethodID(env->GetObjectClass(progress), "step", "(JJ)Z");
    return install(text(env, user).c_str(), text(env, cia).c_str(), [](void *context, uint64_t done, uint64_t total) {
        auto *r = static_cast<Report *>(context);
        if (r->step) r->env->CallBooleanMethod(r->target, r->step, (jlong)done, (jlong)total);
    }, &report);
}

JNI(jstring, start)(JNIEnv *env, jobject, jstring core, jbyteArray data, jstring path, jstring system, jstring saves,
                    jstring battery, jstring content, jobjectArray options, jboolean room) {
    if (auto old = swap(nullptr)) old->stop();
    Request request;
    request.room = room;
    request.core = text(env, core);
    request.path = text(env, path);
    request.system = text(env, system);
    request.saves = text(env, saves);
    request.battery = text(env, battery);
    request.content = text(env, content);
    request.data.resize(size_t(env->GetArrayLength(data)));
    env->GetByteArrayRegion(data, 0, jsize(request.data.size()), reinterpret_cast<jbyte *>(request.data.data()));
    for (jsize i = 0; i + 1 < env->GetArrayLength(options); i += 2) {
        auto key = static_cast<jstring>(env->GetObjectArrayElement(options, i));
        auto value = static_cast<jstring>(env->GetObjectArrayElement(options, i + 1));
        request.options[text(env, key)] = text(env, value);
    }
    auto next = std::make_shared<Host>();
    if (request.core.find("dolphin") != std::string::npos) {
        next->centreY = 0.76f;
        next->reachX = 0.66f;
        next->reachY = 0.87f;
    }
    const std::string problem = next->start(std::move(request));
    if (!problem.empty()) return env->NewStringUTF(problem.c_str());
    swap(next);
    return nullptr;
}

JNI(void, stop)(JNIEnv *, jobject) {
    if (auto old = swap(nullptr)) old->stop();
}

JNI(void, surface)(JNIEnv *env, jobject, jobject surface) {
    auto host = game();
    if (!host) return;
    ANativeWindow *window = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    host->call([window, &host] {
        host->picture.attach(window);
        if (!window) return;
        host->picture.rate(host->shownRate());
        host->present(true);
    });
}

// Pieces of the picture in places of their own, eight numbers each: the piece's left, top, width and height in shares of
// the picture, then its place's in pixels. None: the whole picture, as `viewport` places it.
JNI(void, pieces)(JNIEnv *env, jobject, jfloatArray values) {
    auto host = game();
    if (!host) return;
    float read[16]{};
    const int count = values ? std::min(2, int(env->GetArrayLength(values)) / 8) : 0;
    if (count > 0) env->GetFloatArrayRegion(values, 0, count * 8, read);
    host->call([=, &host] {
        Picture &p = host->picture;
        std::copy(read, read + 16, p.pieces);
        p.pieceCount = count;
        host->present(false);
    });
}

JNI(void, viewport)(JNIEnv *, jobject, jint left, jint top, jint right, jint bottom, jboolean smooth, jfloat shape,
                      jboolean cover, jint effect, jboolean unlit, jboolean twoScreens, jfloat zoom, jfloat dx, jfloat dy, jboolean glow) {
    auto host = game();
    if (!host) return;
    host->call([=, &host] {
        Picture &p = host->picture;
        p.left = left;
        p.top = top;
        p.right = right;
        p.bottom = bottom;
        p.smooth = smooth;
        p.shape = shape;
        p.cover = cover;
        p.effect = effect;
        p.unlit = unlit;
        p.twoScreens = twoScreens;
        p.zoom = zoom > 0 ? zoom : 1.0f;
        p.dx = dx;
        p.dy = dy;
        p.glow = glow;
        host->present(false);
    });
}

JNI(void, run)(JNIEnv *, jobject, jboolean on) { if (auto host = game()) host->run(on); }
JNI(jint, cheats)(JNIEnv *env, jobject, jint way, jobjectArray codes, jintArray words) {
    auto host = game();
    if (!host) return -1;
    std::vector<std::string> list;
    for (jsize i = 0; codes && i < env->GetArrayLength(codes); i++) {
        auto code = static_cast<jstring>(env->GetObjectArrayElement(codes, i));
        list.push_back(text(env, code));
        env->DeleteLocalRef(code);
    }
    std::vector<uint32_t> numbers(words ? size_t(env->GetArrayLength(words)) : 0);
    if (!numbers.empty()) env->GetIntArrayRegion(words, 0, jsize(numbers.size()), reinterpret_cast<jint *>(numbers.data()));
    int taken = -1;
    host->call([&] { taken = host->cheats(way, list, numbers); });
    return taken;
}
// What the online cheat lists know the game by: a 3DS title ID, or a GameCube or Wii disc ID and its revision ("GXXE01 1").
JNI(jstring, cheatId)(JNIEnv *env, jobject) {
    auto host = game();
    std::string id;
    if (host) host->call([&] {
        if (host->core.title_3ds) {
            if (const uint64_t title = host->core.title_3ds()) {
                char hex[17];
                snprintf(hex, sizeof hex, "%016llX", static_cast<unsigned long long>(title));
                id = hex;
            }
        } else if (host->core.dolphin_disc) {
            char disc[7] = {};
            uint16_t revision = 0;
            if (host->core.dolphin_disc(disc, &revision)) id = std::string(disc) + " " + std::to_string(revision);
        }
    });
    return env->NewStringUTF(id.c_str());
}
JNI(void, reset)(JNIEnv *, jobject) { if (auto host = game()) host->restart(); }
// An environment variable the cores read (KESTREL_NETPLAY_RTC and so on), set here rather than with Os.setenv: on a device
// that runs this app's ARM code by translation (an x86 emulator or Chromebook), that code has a C library and an
// environment of its own, which Java's Os.setenv never reaches. Null unsets it.
JNI(void, env)(JNIEnv *env, jobject, jstring name, jstring value) {
    const std::string key = text(env, name);
    if (value) setenv(key.c_str(), text(env, value).c_str(), 1); else unsetenv(key.c_str());
}
// The same variable as the emulators read it, or null: for the self-test, which can't see this environment from Java either.
JNI(jstring, envValue)(JNIEnv *env, jobject, jstring name) {
    const char *value = getenv(text(env, name).c_str());
    return value ? env->NewStringUTF(value) : nullptr;
}
JNI(void, option)(JNIEnv *env, jobject, jstring key, jstring value) {
    auto host = game();
    if (!host) return;
    host->call([name = text(env, key), next = text(env, value), &host] { host->choose(name, next); });
}
JNI(void, speed)(JNIEnv *, jobject, jfloat value) { if (auto host = game()) host->speed = value; }
JNI(void, volume)(JNIEnv *, jobject, jfloat value) { if (auto host = game()) host->sound.volume = value; }
JNI(void, latency)(JNIEnv *, jobject, jint value) { if (auto host = game()) host->call([value, &host] { host->sound.latency(value); }); }
JNI(void, ahead)(JNIEnv *, jobject, jint value) {
    if (auto host = game()) host->call([value, &host] { host->ahead = value; host->aheadSlow = host->aheadMisses = 0; });
}
JNI(jint, aheadNews)(JNIEnv *, jobject) { auto host = game(); return host ? host->aheadNews.exchange(0) : 0; }
JNI(jint, exact)(JNIEnv *, jobject, jint count) { auto host = game(); return host ? host->exact(count) : -1; }
// Eight bits a motor, player 1's strong one lowest.
JNI(jlong, rumble)(JNIEnv *, jobject) {
    auto host = game();
    uint64_t all = 0;
    if (host) for (int i = 0; i < 8; i++) all |= uint64_t(host->rumble[i / 2][i % 2].load()) << (i * 8);
    return jlong(all);
}
JNI(jboolean, save)(JNIEnv *env, jobject, jstring path) { auto host = game(); return host && host->save(text(env, path)); }
JNI(jboolean, load)(JNIEnv *env, jobject, jstring path) { auto host = game(); return host && host->restore(text(env, path)); }
JNI(jfloat, rate)(JNIEnv *, jobject) { auto host = game(); return host ? jfloat(host->fps) : 0; }
JNI(jlong, frames)(JNIEnv *, jobject) { auto host = game(); return host ? jlong(host->frames.load()) : 0; }
// How many of the console's frames the loop runs in the time of one, out of an online room (which keeps 1).
// Battery saver: about half the pictures shown of a 50 or 60 a second game, which still makes every frame.
JNI(void, cap)(JNIEnv *, jobject, jboolean on) {
    auto host = game();
    if (!host || host->capped == bool(on)) return;
    host->capped = on;
    host->call([&host] { host->picture.rate(host->shownRate()); });
}
JNI(jlong, shown)(JNIEnv *, jobject) { auto host = game(); return host ? jlong(host->presented.load()) : 0; }
JNI(jfloat, aspect)(JNIEnv *, jobject) {
    auto host = game();
    return host ? jfloat(host->picture.turn & 1 ? 1.0 / host->aspect : host->aspect) : 0;
}

// The replay (emulation/Replay.kt): the picture drawn into the encoder's surface too, and the sound copied, or neither.
JNI(jboolean, record)(JNIEnv *env, jobject, jobject surface, jint width, jint height) {
    auto host = game();
    if (!host) return false;
    ANativeWindow *window = surface ? ANativeWindow_fromSurface(env, surface) : nullptr;
    bool ok = false, ran = false;
    host->call([&] { ran = true; ok = host->picture.record(window, width, height); });
    if (!ran && window) ANativeWindow_release(window);
    host->sound.tapping = ok && window;
    return ok;
}
JNI(jint, recordSound)(JNIEnv *env, jobject, jshortArray into) {
    auto host = game();
    if (!host) return 0;
    const jsize room = env->GetArrayLength(into) / 2;
    std::vector<int16_t> taken(size_t(room) * 2);
    const size_t count = host->sound.take(taken.data(), size_t(room));
    if (count) env->SetShortArrayRegion(into, 0, jsize(count * 2), taken.data());
    return jint(count);
}
// The self-test: the middle pixel last drawn for the encoder (-1 before), and a look at the next one.
JNI(jint, recordProbe)(JNIEnv *, jobject) {
    auto host = game();
    if (!host) return -1;
    const int seen = host->picture.probed.load();
    host->picture.probing = true;
    return seen;
}
JNI(jint, recordRate)(JNIEnv *, jobject) { auto host = game(); return host ? host->sound.rate() : 0; }
JNI(jdouble, recordClock)(JNIEnv *, jobject) { auto host = game(); return host ? host->clock() : 0; }

JNI(jfloat, pace)(JNIEnv *, jobject) { auto host = game(); return host ? std::max(0.1f, host->speed.load()) : 0; }
JNI(jint, peak)(JNIEnv *, jobject) { auto host = game(); return host ? host->sound.peak.load() : 0; }
// The shared log's file for the emulator's lines (emulation/AppLog.kt), opened once.
JNI(void, logOpen)(JNIEnv *env, jobject, jstring path) {
    const char *p = env->GetStringUTFChars(path, nullptr);
    ring::open(p);
    env->ReleaseStringUTFChars(path, p);
}
JNI(jstring, coreName)(JNIEnv *env, jobject) { auto host = game(); return env->NewStringUTF(host ? host->coreName.c_str() : ""); }

static jintArray numbers(JNIEnv *env, const std::vector<jint> &all) {
    if (all.empty()) return nullptr;
    jintArray result = env->NewIntArray(jsize(all.size()));
    if (result) env->SetIntArrayRegion(result, 0, jsize(all.size()), all.data());
    return result;
}
JNI(void, remember)(JNIEnv *, jobject, jint limit, jint pictureEvery) {
    if (auto host = game()) host->remember(unsigned(std::max(0, limit)), unsigned(std::max(1, pictureEvery)));
}

JNI(void, rewindPace)(JNIEnv *, jobject, jint every, jint most, jfloat budget, jint largestMegabytes) {
    if (auto host = game()) host->rewindPace(unsigned(std::max(1, every)), unsigned(std::max(1, most)), double(budget), size_t(std::max(1, largestMegabytes)) << 20);
}
JNI(jintArray, moments)(JNIEnv *env, jobject) { auto host = game(); return numbers(env, host ? host->moments() : std::vector<jint>()); }
JNI(jintArray, momentPicture)(JNIEnv *env, jobject, jint index) {
    auto host = game();
    return numbers(env, host && index >= 0 ? host->momentPicture(size_t(index)) : std::vector<jint>());
}
JNI(jboolean, goBack)(JNIEnv *, jobject, jint index) { auto host = game(); return host && index >= 0 && host->goBack(size_t(index)); }

JNI(void, room)(JNIEnv *env, jobject, jobject room) {
    auto host = game();
    if (!host) return;
    JavaVM *vm = nullptr;
    env->GetJavaVM(&vm);
    host->enter(vm, room ? env->NewGlobalRef(room) : nullptr);
}
JNI(jbyteArray, state)(JNIEnv *env, jobject) {
    auto host = game();
    const std::vector<uint8_t> data = host ? host->state() : std::vector<uint8_t>();
    if (data.empty()) return nullptr;
    jbyteArray result = env->NewByteArray(jsize(data.size()));
    if (result) env->SetByteArrayRegion(result, 0, jsize(data.size()), reinterpret_cast<const jbyte *>(data.data()));
    return result;
}
// Piece `index` of `count` of the console's main memory (docs/online-cores.md, section 4, "21 memory"): bytes
// size*index/count up to size*(index+1)/count. Null when the emulator gives none. On the game's thread, between frames.
// The link cable (emulation/LinkCable.kt): in or out; the other device's bytes; and this game's, waiting up to `wait`
// milliseconds for one. Null when there are none.
JNI(jboolean, link)(JNIEnv *, jobject, jboolean on) {
    auto host = game();
    return host && host->link(on);
}
JNI(void, linkGive)(JNIEnv *env, jobject, jbyteArray bytes) {
    const jsize size = env->GetArrayLength(bytes);
    std::vector<uint8_t> copy(static_cast<size_t>(size));
    env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte *>(copy.data()));
    std::lock_guard<std::mutex> hold(cable::lock);
    if (cable::in.size() < 65536) cable::in.insert(cable::in.end(), copy.begin(), copy.end());
}
JNI(jbyteArray, linkTake)(JNIEnv *env, jobject, jint wait) {
    std::vector<uint8_t> taken;
    {
        std::unique_lock<std::mutex> hold(cable::lock);
        cable::sent.wait_for(hold, std::chrono::milliseconds(std::max(0, int(wait))), [] { return !cable::out.empty(); });
        taken.assign(cable::out.begin(), cable::out.end());
        cable::out.clear();
    }
    if (taken.empty()) return nullptr;
    jbyteArray result = env->NewByteArray(jsize(taken.size()));
    if (result) env->SetByteArrayRegion(result, 0, jsize(taken.size()), reinterpret_cast<const jbyte *>(taken.data()));
    return result;
}
JNI(jbyteArray, memoryPiece)(JNIEnv *env, jobject, jint index, jint count) {
    auto host = game();
    if (!host || count <= 0 || index < 0 || index >= count) return nullptr;
    const auto *memory = static_cast<const uint8_t *>(host->core.get_memory_data(RETRO_MEMORY_SYSTEM_RAM));
    const uint64_t size = memory ? host->core.get_memory_size(RETRO_MEMORY_SYSTEM_RAM) : 0;
    if (!size) return nullptr;
    const uint64_t from = size * uint64_t(index) / uint64_t(count), to = size * uint64_t(index + 1) / uint64_t(count);
    jbyteArray result = env->NewByteArray(jsize(to - from));
    if (result) env->SetByteArrayRegion(result, 0, jsize(to - from), reinterpret_cast<const jbyte *>(memory + from));
    return result;
}
// The console's save memory (RETRO_MEMORY_SAVE_RAM) as it is: a PlayStation's memory card, which its states leave out.
JNI(jbyteArray, saveRam)(JNIEnv *env, jobject) {
    auto host = game();
    const auto *memory = host ? static_cast<const uint8_t *>(host->core.get_memory_data(RETRO_MEMORY_SAVE_RAM)) : nullptr;
    const size_t size = memory ? host->core.get_memory_size(RETRO_MEMORY_SAVE_RAM) : 0;
    if (!size) return nullptr;
    jbyteArray result = env->NewByteArray(jsize(size));
    if (result) env->SetByteArrayRegion(result, 0, jsize(size), reinterpret_cast<const jbyte *>(memory));
    return result;
}
// Puts `bytes` in its place: false unless they are exactly its size. Only in memory: a guest's card is never written out.
JNI(jboolean, takeSaveRam)(JNIEnv *env, jobject, jbyteArray bytes) {
    auto host = game();
    auto *memory = host ? static_cast<uint8_t *>(host->core.get_memory_data(RETRO_MEMORY_SAVE_RAM)) : nullptr;
    const size_t size = memory ? host->core.get_memory_size(RETRO_MEMORY_SAVE_RAM) : 0;
    if (!size || size_t(env->GetArrayLength(bytes)) != size) return false;
    env->GetByteArrayRegion(bytes, 0, jsize(size), reinterpret_cast<jbyte *>(memory));
    return true;
}
JNI(jboolean, takeState)(JNIEnv *env, jobject, jbyteArray state) {
    auto host = game();
    if (!host) return false;
    std::vector<uint8_t> data(size_t(env->GetArrayLength(state)));
    env->GetByteArrayRegion(state, 0, jsize(data.size()), reinterpret_cast<jbyte *>(data.data()));
    return host->state(data);
}
JNI(jobjectArray, recorded)(JNIEnv *env, jobject, jintArray pads, jint players) {
    auto host = game();
    if (!host) return nullptr;
    std::vector<int32_t> all(size_t(env->GetArrayLength(pads)));
    env->GetIntArrayRegion(pads, 0, jsize(all.size()), reinterpret_cast<jint *>(all.data()));
    const auto found = host->recorded(all, players);
    jobjectArray result = env->NewObjectArray(jsize(found.size()), env->FindClass("[B"), nullptr);
    for (size_t i = 0; result && i < found.size(); i++) {
        jbyteArray one = env->NewByteArray(jsize(found[i].size()));
        if (!one) return nullptr;
        env->SetByteArrayRegion(one, 0, jsize(found[i].size()), reinterpret_cast<const jbyte *>(found[i].data()));
        env->SetObjectArrayElement(result, jsize(i), one);
        env->DeleteLocalRef(one);
    }
    return result;
}
JNI(void, runQuietly)(JNIEnv *, jobject) { if (auto host = game()) host->quiet(); }
JNI(jobjectArray, options)(JNIEnv *env, jobject) {
    auto host = game();
    const auto all = host ? host->chosen() : std::map<std::string, std::string>();
    jclass type = env->FindClass("java/lang/String");
    jobjectArray result = env->NewObjectArray(jsize(all.size() * 2), type, nullptr);
    jsize i = 0;
    for (const auto &option : all) {
        for (const std::string *part : {&option.first, &option.second}) {
            jstring value = env->NewStringUTF(part->c_str());
            env->SetObjectArrayElement(result, i++, value);
            env->DeleteLocalRef(value);
        }
    }
    return result;
}

JNI(void, input)(JNIEnv *, jobject, jint port, jint buttons, jint lx, jint ly, jint rx, jint ry) {
    auto host = game();
    if (!host || port < 0 || port > 3) return;
    Pad &pad = host->pads[port];
    pad.buttons = uint32_t(buttons);
    pad.axes[0] = int16_t(lx);
    pad.axes[1] = int16_t(ly);
    pad.axes[2] = int16_t(rx);
    pad.axes[3] = int16_t(ry);
}

// A finger on the picture. Outside it, the touch is held at the nearest edge.
JNI(void, motion)(JNIEnv *, jobject, jfloat ax, jfloat ay, jfloat az, jfloat gx, jfloat gy, jfloat gz) {
    const float values[6] = {ax, ay, az, gx, gy, gz};
    for (int i = 0; i < 6; i++) motion[0][i].store(values[i], std::memory_order_relaxed);
}
// One player's Wii Remote's motion (WiiMotion.kt), in Dolphin's axes: g, then radians a second.
JNI(void, motionAt)(JNIEnv *, jobject, jint port, jfloat ax, jfloat ay, jfloat az, jfloat gx, jfloat gy, jfloat gz) {
    if (port < 0 || port > 3) return;
    const float values[6] = {ax, ay, az, gx, gy, gz};
    for (int i = 0; i < 6; i++) motion[port][i].store(values[i], std::memory_order_relaxed);
}
// Which players' Remotes move by sensors, from the next time their controller is set; before a game starts, from its start.
JNI(void, moving)(JNIEnv *, jobject, jint mask) { moving.store(unsigned(mask) & 15u); }
// A player's controller again, as the game runs: Dolphin then asks again whether it has sensors, and takes MotionPlus or not.
JNI(void, device)(JNIEnv *, jobject, jint port, jint device) {
    auto host = game();
    if (!host || port < 0 || port > 3) return;
    host->device(unsigned(port), unsigned(device));
}
// For the self-test: each port's controller, the ports that move by sensors, how often the emulator read them, and the
// pointer (x, y from -32767 to 32767, and whether a finger holds it).
JNI(jintArray, inputState)(JNIEnv *env, jobject) {
    auto host = game();
    const jint values[9] = {jint(devices[0]), jint(devices[1]), jint(devices[2]), jint(devices[3]), jint(moving.load()), jint(sensorReads.load()),
                            host ? jint(host->pointX.load()) : 0, host ? jint(host->pointY.load()) : 0, host ? jint(host->pointing.load()) : 0};
    jintArray result = env->NewIntArray(9);
    if (result) env->SetIntArrayRegion(result, 0, 9, values);
    return result;
}
JNI(void, key)(JNIEnv *, jobject, jint code, jboolean down) {
    if (auto host = game()) host->key(unsigned(code), down);
}
JNI(void, pointer)(JNIEnv *, jobject, jfloat x, jfloat y, jboolean down) {
    auto host = game();
    if (!host) return;
    const auto &p = host->picture.placed;
    if (down && p[2] > 0 && p[3] > 0) {
        host->point((x - p[0]) / p[2], (y - p[1]) / p[3]);
    }
    host->pointing = down;
}

// Lining up the Wii's pointer: the emulator's own pointer at (x, y), from -1 to 1, with nothing pressed.
JNI(void, aimRaw)(JNIEnv *, jobject, jfloat x, jfloat y) {
    auto host = game();
    if (!host) return;
    host->pointX = int16_t(std::clamp(x, -1.0f, 1.0f) * 32767);
    host->pointY = int16_t(std::clamp(y, -1.0f, 1.0f) * 32767);
    host->pointing = false;
}
// Where the emulator centres its pointer on the picture and how far half its range reaches, from 0 to 1 of the picture:
// a game's own, as the player lined it up. Below 0 is the emulator's usual.
JNI(void, pointerReach)(JNIEnv *, jobject, jfloat cx, jfloat cy, jfloat rx, jfloat ry) {
    auto host = game();
    if (!host || rx <= 0 || ry <= 0) return;
    host->centreX = cx;
    host->centreY = cy;
    host->reachX = rx;
    host->reachY = ry;
}
// A game on several discs: how many, and which is in (from 0). Null for a game on one, or an emulator that can't change them.
JNI(jintArray, discs)(JNIEnv *env, jobject) {
    auto host = game();
    if (!host) return nullptr;
    std::pair<unsigned, unsigned> found{0, 0};
    host->call([&found, &host] { found = host->discs(); });
    if (found.first < 2) return nullptr;
    const jint both[2] = {jint(found.first), jint(found.second)};
    jintArray result = env->NewIntArray(2);
    if (result) env->SetIntArrayRegion(result, 0, 2, both);
    return result;
}
// The next disc in: its number from 0, or -1 when it couldn't be changed.
JNI(jint, nextDisc)(JNIEnv *, jobject) {
    auto host = game();
    if (!host) return -1;
    int next = -1;
    host->call([&next, &host] { next = host->nextDisc(); });
    return next;
}

// A point on the screen as a share of the picture's width and height; null before a picture is placed.
JNI(jfloatArray, onPicture)(JNIEnv *env, jobject, jfloat x, jfloat y) {
    auto host = game();
    if (!host) return nullptr;
    const auto &p = host->picture.placed;
    if (p[2] <= 0 || p[3] <= 0) return nullptr;
    const jfloat at[2] = {(x - p[0]) / float(p[2]), (y - p[1]) / float(p[3])};
    jfloatArray result = env->NewFloatArray(2);
    if (result) env->SetFloatArrayRegion(result, 0, 2, at);
    return result;
}

// Where a phone points, from 0 to 1 across the picture and down it: the Wii's pointer, with nothing touched.
JNI(void, aim)(JNIEnv *, jobject, jfloat x, jfloat y) {
    auto host = game();
    if (!host) return;
    host->point(x, y);
}

// The picture on screen: width, height, its shape (times 10000), then one ARGB value a pixel.
JNI(jintArray, picture)(JNIEnv *env, jobject) {
    std::vector<jint> out;
    auto host = game();
    if (host) host->call([&out, &host] {
        const Frame f = host->frame.drawn3d ? host->picture.read(host->frame) : host->frame;
        if (!f.width) return;
        const size_t count = size_t(f.width) * f.height;
        const int turn = host->picture.turn;
        const unsigned width = turn & 1 ? f.height : f.width, height = turn & 1 ? f.width : f.height;
        out.reserve(count + 3);
        out.push_back(jint(width));
        out.push_back(jint(height));
        out.push_back(jint((turn & 1 ? 1.0 / host->aspect : host->aspect) * 10000));
        for (size_t k = 0; k < count; k++) {
            out.push_back(jint(colour(f, spot(f, turn, unsigned(k % width), unsigned(k / width)))));
        }
    });
    if (out.empty()) return nullptr;
    jintArray result = env->NewIntArray(jsize(out.size()));
    env->SetIntArrayRegion(result, 0, jsize(out.size()), out.data());
    return result;
}
