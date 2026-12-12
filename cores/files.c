/*
 * Linked into the emulators that open a game's files themselves (discs). The player's folder is only reachable through
 * Android's folder permission, not by path, so paths under /kestrel-game/ are opened by the app, which hands back a file
 * descriptor. Nothing is copied. Every other path goes to Android as usual. The linker's --wrap sends the calls here.
 */
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <sys/stat.h>
#include <unistd.h>

#define HIDDEN __attribute__((visibility("hidden")))
#define FOLDER "/kestrel-game/"

FILE *__real_fopen(const char *path, const char *mode);
int __real_open(const char *path, int flags, ...);
int __real___open_2(const char *path, int flags);
int __real_stat(const char *path, struct stat *out);
int __real_lstat(const char *path, struct stat *out);
int __real_access(const char *path, int mode);

static int ours(const char *path) { return path && !strncmp(path, FOLDER, sizeof FOLDER - 1); }

static int fetch(const char *path) {
    static int (*door)(const char *);
    if (!door) {
        void *host = dlopen("libkestrelhost.so", RTLD_NOW | RTLD_NOLOAD);
        if (host) door = (int (*)(const char *)) dlsym(host, "kestrel_open");
    }
    const int file = door ? door(path + sizeof FOLDER - 1) : -1;
    if (file < 0) errno = ENOENT;
    return file;
}

HIDDEN FILE *__wrap_fopen(const char *path, const char *mode) {
    if (!ours(path)) return __real_fopen(path, mode);
    if (strpbrk(mode, "wa+")) { errno = EROFS; return NULL; }
    const int file = fetch(path);
    if (file < 0) return NULL;
    FILE *stream = fdopen(file, "rb");
    if (!stream) close(file);
    return stream;
}
HIDDEN FILE *__wrap_fopen64(const char *path, const char *mode) { return __wrap_fopen(path, mode); }

static int open_ours(const char *path, int flags) {
    if ((flags & O_ACCMODE) != O_RDONLY || (flags & O_CREAT)) { errno = EROFS; return -1; }
    return fetch(path);
}
HIDDEN int __wrap_open(const char *path, int flags, ...) {
    va_list rest;
    va_start(rest, flags);
    const int mode = (flags & (O_CREAT | O_TMPFILE)) ? va_arg(rest, int) : 0;
    va_end(rest);
    return ours(path) ? open_ours(path, flags) : __real_open(path, flags, mode);
}
HIDDEN int __wrap_open64(const char *path, int flags, ...) {
    va_list rest;
    va_start(rest, flags);
    const int mode = (flags & (O_CREAT | O_TMPFILE)) ? va_arg(rest, int) : 0;
    va_end(rest);
    return __wrap_open(path, flags, mode);
}
HIDDEN int __wrap___open_2(const char *path, int flags) { return ours(path) ? open_ours(path, flags) : __real___open_2(path, flags); }

static int stat_ours(const char *path, struct stat *out) {
    const size_t length = strlen(path);
    if (length == sizeof FOLDER - 1) { /* the folder itself */
        memset(out, 0, sizeof *out);
        out->st_mode = S_IFDIR | 0555;
        return 0;
    }
    const int file = fetch(path);
    if (file < 0) return -1;
    const int result = fstat(file, out);
    close(file);
    return result;
}
HIDDEN int __wrap_stat(const char *path, struct stat *out) { return ours(path) ? stat_ours(path, out) : __real_stat(path, out); }
HIDDEN int __wrap_lstat(const char *path, struct stat *out) { return ours(path) ? stat_ours(path, out) : __real_lstat(path, out); }
HIDDEN int __wrap_stat64(const char *path, struct stat64 *out) { return __wrap_stat(path, (struct stat *) out); }
HIDDEN int __wrap_access(const char *path, int mode) {
    if (!ours(path)) return __real_access(path, mode);
    if (mode & W_OK) { errno = EROFS; return -1; }
    struct stat unused;
    return stat_ours(path, &unused);
}
