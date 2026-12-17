// A CD image kept as a CHD, read sector by sector for Add games (library/Discs.kt): Sega CD and Saturn discs both start
// with a data track, so only their first sector tells them apart ("SEGADISCSYSTEM" against "SEGA SEGASATURN"), as the
// iPhone's CHDFirstSector reads it. libchdr (CMakeLists.txt) decodes only the hunks holding the frames asked for.
#include <jni.h>

#include <cstdio>
#include <cstring>
#include <unistd.h>
#include <vector>

#include <libchdr/chd.h>

namespace {
constexpr uint32_t FRAME = 2448;  // a CD frame as chdman stores it: the 2352-byte sector, then 96 bytes of subcode
constexpr uint32_t SECTOR = 2352;
}

// `count` whole sectors from frame `first`, read through the player's file descriptor (which stays theirs); fewer at the
// end of the disc, or null when it isn't a CD image libchdr can open.
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_samgoldsteinm_kestrellab_emulation_Native_chdSectors(JNIEnv *env, jobject, jint fd, jint first, jint count) {
    if (fd < 0 || first < 0 || count <= 0 || count > 512) return nullptr;
    int own = dup(fd);
    if (own < 0) return nullptr;
    FILE *file = fdopen(own, "rb");
    if (!file) { close(own); return nullptr; }
    chd_file *chd = nullptr;
    if (chd_open_file(file, CHD_OPEN_READ, nullptr, &chd) != CHDERR_NONE || !chd) { fclose(file); return nullptr; }
    const chd_header *header = chd_get_header(chd);
    std::vector<uint8_t> out;
    if (header && header->hunkbytes >= FRAME && header->hunkbytes % FRAME == 0 && header->hunkbytes <= (16u << 20)) {
        const uint32_t perHunk = header->hunkbytes / FRAME;
        std::vector<uint8_t> hunk(header->hunkbytes);
        int64_t loaded = -1;
        out.reserve(size_t(count) * SECTOR);
        for (int i = 0; i < count; i++) {
            const uint32_t frame = uint32_t(first) + uint32_t(i);
            const uint32_t at = frame / perHunk;
            if (at >= header->totalhunks) break;
            if (int64_t(at) != loaded) {
                if (chd_read(chd, at, hunk.data()) != CHDERR_NONE) break;
                loaded = at;
            }
            const uint8_t *sector = hunk.data() + size_t(frame % perHunk) * FRAME;
            out.insert(out.end(), sector, sector + SECTOR);
        }
    }
    chd_close(chd);
    fclose(file);
    if (out.empty()) return nullptr;
    jbyteArray result = env->NewByteArray(jsize(out.size()));
    if (result) env->SetByteArrayRegion(result, 0, jsize(out.size()), reinterpret_cast<const jbyte *>(out.data()));
    return result;
}
