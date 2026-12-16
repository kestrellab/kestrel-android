// SPDX-License-Identifier: GPL-3.0-or-later
// Kestrel Lab: AES-128 (ECB and CBC, no padding) and SHA-256 behind the CommonCrypto calls n3ds-crypto makes. On an
// ARM processor with the AES instructions (nearly every 64-bit Android device) blocks go through them
// (kestrel_cc_arm.c); otherwise through plain C tables built at first use. No key is stored here.
#include "CommonCrypto/CommonCrypto.h"

#include <pthread.h>
#include <stdlib.h>
#include <string.h>

#if defined(__aarch64__) && defined(__linux__)
#include <sys/auxv.h>
#ifndef HWCAP_AES
#define HWCAP_AES (1 << 3)
#endif
int kestrel_cc_arm_ecb(int decrypt, const uint8_t *round_keys, const uint8_t *in, uint8_t *out, size_t blocks);
int kestrel_cc_arm_cbc_decrypt(const uint8_t *round_keys, const uint8_t iv[16], const uint8_t *in, uint8_t *out, size_t blocks);
#endif

// ---------------------------------------------------------------- tables

static uint8_t sbox[256], inv_sbox[256];
static uint32_t te[4][256], td[4][256];
static pthread_once_t tables_once = PTHREAD_ONCE_INIT;
static int hardware;

static uint8_t xtime(uint8_t x) { return (uint8_t)((x << 1) ^ ((x & 0x80) ? 0x1B : 0)); }
static uint8_t mul(uint8_t a, uint8_t b)
{
    uint8_t r = 0;
    while (b) {
        if (b & 1) r ^= a;
        a = xtime(a);
        b >>= 1;
    }
    return r;
}
static uint32_t ror8(uint32_t x) { return (x >> 8) | (x << 24); }

static void make_tables(void)
{
    // The S-box from the multiplicative inverse in GF(2^8) and the affine map.
    uint8_t p = 1, q = 1;
    do {
        p = (uint8_t)(p ^ (p << 1) ^ ((p & 0x80) ? 0x1B : 0));
        q ^= (uint8_t)(q << 1);
        q ^= (uint8_t)(q << 2);
        q ^= (uint8_t)(q << 4);
        if (q & 0x80) q ^= 0x09;
        uint8_t x = (uint8_t)(q ^ (uint8_t)((q << 1) | (q >> 7)) ^ (uint8_t)((q << 2) | (q >> 6)) ^
                              (uint8_t)((q << 3) | (q >> 5)) ^ (uint8_t)((q << 4) | (q >> 4)));
        sbox[p] = x ^ 0x63;
    } while (p != 1);
    sbox[0] = 0x63;
    for (int i = 0; i < 256; ++i) inv_sbox[sbox[i]] = (uint8_t)i;
    // Little-endian column words: byte 0 of the word is row 0.
    for (int i = 0; i < 256; ++i) {
        uint8_t s = sbox[i];
        uint32_t e = (uint32_t)mul(s, 2) | (uint32_t)s << 8 | (uint32_t)s << 16 | (uint32_t)mul(s, 3) << 24;
        uint8_t v = inv_sbox[i];
        uint32_t d = (uint32_t)mul(v, 14) | (uint32_t)mul(v, 9) << 8 | (uint32_t)mul(v, 13) << 16 | (uint32_t)mul(v, 11) << 24;
        for (int t = 0; t < 4; ++t) {
            te[t][i] = e;
            td[t][i] = d;
            e = (e << 8) | (e >> 24);
            d = (d << 8) | (d >> 24);
        }
    }
#if defined(__aarch64__) && defined(__linux__)
    hardware = (getauxval(AT_HWCAP) & HWCAP_AES) != 0;
#endif
}

int kestrel_cc_hardware_aes(void)
{
    pthread_once(&tables_once, make_tables);
    return hardware;
}

// ---------------------------------------------------------------- AES-128

typedef struct aes_key {
    uint8_t enc[11][16]; // round keys, in byte order
    uint8_t dec[11][16]; // the equivalent inverse cipher's round keys (InvMixColumns on rounds 1..9), last first
} aes_key;

static uint32_t load32(const uint8_t *p) { return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }
static void store32(uint8_t *p, uint32_t v) { p[0] = (uint8_t)v; p[1] = (uint8_t)(v >> 8); p[2] = (uint8_t)(v >> 16); p[3] = (uint8_t)(v >> 24); }

static void inv_mix_column(uint8_t *c)
{
    uint8_t a = c[0], b = c[1], d = c[2], e = c[3];
    c[0] = mul(a, 14) ^ mul(b, 11) ^ mul(d, 13) ^ mul(e, 9);
    c[1] = mul(a, 9) ^ mul(b, 14) ^ mul(d, 11) ^ mul(e, 13);
    c[2] = mul(a, 13) ^ mul(b, 9) ^ mul(d, 14) ^ mul(e, 11);
    c[3] = mul(a, 11) ^ mul(b, 13) ^ mul(d, 9) ^ mul(e, 14);
}

static void expand(aes_key *k, const uint8_t key[16])
{
    pthread_once(&tables_once, make_tables);
    uint8_t *w = &k->enc[0][0];
    memcpy(w, key, 16);
    uint8_t rcon = 1;
    for (int i = 16; i < 176; i += 4) {
        uint8_t t[4] = {w[i - 4], w[i - 3], w[i - 2], w[i - 1]};
        if (i % 16 == 0) {
            uint8_t first = t[0];
            t[0] = (uint8_t)(sbox[t[1]] ^ rcon);
            t[1] = sbox[t[2]];
            t[2] = sbox[t[3]];
            t[3] = sbox[first];
            rcon = xtime(rcon);
        }
        for (int j = 0; j < 4; ++j) w[i + j] = w[i - 16 + j] ^ t[j];
    }
    for (int r = 0; r <= 10; ++r) {
        memcpy(k->dec[r], k->enc[10 - r], 16);
        if (r > 0 && r < 10)
            for (int c = 0; c < 4; ++c) inv_mix_column(k->dec[r] + 4 * c);
    }
}

static void encrypt_block(const aes_key *k, const uint8_t in[16], uint8_t out[16])
{
    uint32_t s0 = load32(in) ^ load32(k->enc[0]), s1 = load32(in + 4) ^ load32(k->enc[0] + 4);
    uint32_t s2 = load32(in + 8) ^ load32(k->enc[0] + 8), s3 = load32(in + 12) ^ load32(k->enc[0] + 12);
    for (int r = 1; r < 10; ++r) {
        const uint8_t *rk = k->enc[r];
        uint32_t t0 = te[0][s0 & 255] ^ te[1][(s1 >> 8) & 255] ^ te[2][(s2 >> 16) & 255] ^ te[3][s3 >> 24] ^ load32(rk);
        uint32_t t1 = te[0][s1 & 255] ^ te[1][(s2 >> 8) & 255] ^ te[2][(s3 >> 16) & 255] ^ te[3][s0 >> 24] ^ load32(rk + 4);
        uint32_t t2 = te[0][s2 & 255] ^ te[1][(s3 >> 8) & 255] ^ te[2][(s0 >> 16) & 255] ^ te[3][s1 >> 24] ^ load32(rk + 8);
        uint32_t t3 = te[0][s3 & 255] ^ te[1][(s0 >> 8) & 255] ^ te[2][(s1 >> 16) & 255] ^ te[3][s2 >> 24] ^ load32(rk + 12);
        s0 = t0; s1 = t1; s2 = t2; s3 = t3;
    }
    const uint8_t *rk = k->enc[10];
#define LAST(a, b, c, d) ((uint32_t)sbox[(a) & 255] | (uint32_t)sbox[((b) >> 8) & 255] << 8 | (uint32_t)sbox[((c) >> 16) & 255] << 16 | (uint32_t)sbox[(d) >> 24] << 24)
    store32(out, LAST(s0, s1, s2, s3) ^ load32(rk));
    store32(out + 4, LAST(s1, s2, s3, s0) ^ load32(rk + 4));
    store32(out + 8, LAST(s2, s3, s0, s1) ^ load32(rk + 8));
    store32(out + 12, LAST(s3, s0, s1, s2) ^ load32(rk + 12));
#undef LAST
}

static void decrypt_block(const aes_key *k, const uint8_t in[16], uint8_t out[16])
{
    uint32_t s0 = load32(in) ^ load32(k->dec[0]), s1 = load32(in + 4) ^ load32(k->dec[0] + 4);
    uint32_t s2 = load32(in + 8) ^ load32(k->dec[0] + 8), s3 = load32(in + 12) ^ load32(k->dec[0] + 12);
    for (int r = 1; r < 10; ++r) {
        const uint8_t *rk = k->dec[r];
        uint32_t t0 = td[0][s0 & 255] ^ td[1][(s3 >> 8) & 255] ^ td[2][(s2 >> 16) & 255] ^ td[3][s1 >> 24] ^ load32(rk);
        uint32_t t1 = td[0][s1 & 255] ^ td[1][(s0 >> 8) & 255] ^ td[2][(s3 >> 16) & 255] ^ td[3][s2 >> 24] ^ load32(rk + 4);
        uint32_t t2 = td[0][s2 & 255] ^ td[1][(s1 >> 8) & 255] ^ td[2][(s0 >> 16) & 255] ^ td[3][s3 >> 24] ^ load32(rk + 8);
        uint32_t t3 = td[0][s3 & 255] ^ td[1][(s2 >> 8) & 255] ^ td[2][(s1 >> 16) & 255] ^ td[3][s0 >> 24] ^ load32(rk + 12);
        s0 = t0; s1 = t1; s2 = t2; s3 = t3;
    }
    const uint8_t *rk = k->dec[10];
#define LAST(a, b, c, d) ((uint32_t)inv_sbox[(a) & 255] | (uint32_t)inv_sbox[((b) >> 8) & 255] << 8 | (uint32_t)inv_sbox[((c) >> 16) & 255] << 16 | (uint32_t)inv_sbox[(d) >> 24] << 24)
    store32(out, LAST(s0, s3, s2, s1) ^ load32(rk));
    store32(out + 4, LAST(s1, s0, s3, s2) ^ load32(rk + 4));
    store32(out + 8, LAST(s2, s1, s0, s3) ^ load32(rk + 8));
    store32(out + 12, LAST(s3, s2, s1, s0) ^ load32(rk + 12));
#undef LAST
}

static void ecb(const aes_key *k, int decrypt, const uint8_t *in, uint8_t *out, size_t blocks)
{
#if defined(__aarch64__) && defined(__linux__)
    if (hardware && kestrel_cc_arm_ecb(decrypt, decrypt ? &k->dec[0][0] : &k->enc[0][0], in, out, blocks) == 0) return;
#endif
    for (size_t b = 0; b < blocks; ++b) {
        if (decrypt) decrypt_block(k, in + 16 * b, out + 16 * b);
        else encrypt_block(k, in + 16 * b, out + 16 * b);
    }
}

static void cbc(const aes_key *k, int decrypt, const uint8_t iv_in[16], const uint8_t *in, uint8_t *out, size_t blocks)
{
    uint8_t chain[16], next[16], block[16];
    if (iv_in) memcpy(chain, iv_in, 16);
    else memset(chain, 0, 16);
    if (!decrypt) {
        for (size_t b = 0; b < blocks; ++b) {
            for (int i = 0; i < 16; ++i) block[i] = in[16 * b + i] ^ chain[i];
            ecb(k, 0, block, out + 16 * b, 1);
            memcpy(chain, out + 16 * b, 16);
        }
        return;
    }
#if defined(__aarch64__) && defined(__linux__)
    if (hardware && kestrel_cc_arm_cbc_decrypt(&k->dec[0][0], chain, in, out, blocks) == 0) return;
#endif
    for (size_t b = 0; b < blocks; ++b) {
        memcpy(next, in + 16 * b, 16); // `in` may be `out`
        decrypt_block(k, next, block);
        for (int i = 0; i < 16; ++i) out[16 * b + i] = block[i] ^ chain[i];
        memcpy(chain, next, 16);
    }
}

struct kestrel_cc_cryptor {
    aes_key key;
    CCOperation op;
};

CCCryptorStatus CCCrypt(CCOperation op, CCAlgorithm alg, CCOptions options, const void *key, size_t keyLength,
                        const void *iv, const void *dataIn, size_t dataInLength, void *dataOut, size_t dataOutAvailable,
                        size_t *dataOutMoved)
{
    if (alg != kCCAlgorithmAES || keyLength != 16 || (options & kCCOptionPKCS7Padding)) return kCCUnimplemented;
    if (dataInLength % 16 || dataOutAvailable < dataInLength) return kCCParamError;
    aes_key k;
    expand(&k, key);
    if (options & kCCOptionECBMode) ecb(&k, op == kCCDecrypt, dataIn, dataOut, dataInLength / 16);
    else cbc(&k, op == kCCDecrypt, iv, dataIn, dataOut, dataInLength / 16);
    memset(&k, 0, sizeof k);
    if (dataOutMoved) *dataOutMoved = dataInLength;
    return kCCSuccess;
}

CCCryptorStatus CCCryptorCreate(CCOperation op, CCAlgorithm alg, CCOptions options, const void *key, size_t keyLength,
                                const void *iv, CCCryptorRef *cryptorRef)
{
    (void)iv;
    if (alg != kCCAlgorithmAES || keyLength != 16 || !(options & kCCOptionECBMode) || (options & kCCOptionPKCS7Padding))
        return kCCUnimplemented;
    CCCryptorRef ref = calloc(1, sizeof *ref);
    if (!ref) return kCCMemoryFailure;
    expand(&ref->key, key);
    ref->op = op;
    *cryptorRef = ref;
    return kCCSuccess;
}

CCCryptorStatus CCCryptorUpdate(CCCryptorRef ref, const void *dataIn, size_t dataInLength, void *dataOut,
                                size_t dataOutAvailable, size_t *dataOutMoved)
{
    if (!ref || dataInLength % 16 || dataOutAvailable < dataInLength) return kCCParamError;
    ecb(&ref->key, ref->op == kCCDecrypt, dataIn, dataOut, dataInLength / 16);
    if (dataOutMoved) *dataOutMoved = dataInLength;
    return kCCSuccess;
}

CCCryptorStatus CCCryptorRelease(CCCryptorRef ref)
{
    if (ref) {
        memset(ref, 0, sizeof *ref);
        free(ref);
    }
    return kCCSuccess;
}

// ---------------------------------------------------------------- SHA-256 (FIPS 180-4)

static const uint32_t K[64] = {
    0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
    0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
    0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
    0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
    0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
    0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
    0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
    0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
};

#define ROTR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))

static void sha_block(uint32_t h[8], const uint8_t *p)
{
    uint32_t w[64];
    for (int i = 0; i < 16; ++i) w[i] = (uint32_t)p[4 * i] << 24 | (uint32_t)p[4 * i + 1] << 16 | (uint32_t)p[4 * i + 2] << 8 | p[4 * i + 3];
    for (int i = 16; i < 64; ++i) {
        uint32_t s0 = ROTR(w[i - 15], 7) ^ ROTR(w[i - 15], 18) ^ (w[i - 15] >> 3);
        uint32_t s1 = ROTR(w[i - 2], 17) ^ ROTR(w[i - 2], 19) ^ (w[i - 2] >> 10);
        w[i] = w[i - 16] + s0 + w[i - 7] + s1;
    }
    uint32_t a = h[0], b = h[1], c = h[2], d = h[3], e = h[4], f = h[5], g = h[6], k = h[7];
    for (int i = 0; i < 64; ++i) {
        uint32_t t1 = k + (ROTR(e, 6) ^ ROTR(e, 11) ^ ROTR(e, 25)) + ((e & f) ^ (~e & g)) + K[i] + w[i];
        uint32_t t2 = (ROTR(a, 2) ^ ROTR(a, 13) ^ ROTR(a, 22)) + ((a & b) ^ (a & c) ^ (b & c));
        k = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2;
    }
    h[0] += a; h[1] += b; h[2] += c; h[3] += d; h[4] += e; h[5] += f; h[6] += g; h[7] += k;
}

int CC_SHA256_Init(CC_SHA256_CTX *c)
{
    static const uint32_t start[8] = {0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
    memcpy(c->state, start, sizeof start);
    c->length = 0;
    c->used = 0;
    return 1;
}

int CC_SHA256_Update(CC_SHA256_CTX *c, const void *data, CC_LONG len)
{
    const uint8_t *p = data;
    c->length += len;
    if (c->used) {
        size_t take = 64 - c->used < len ? 64 - c->used : len;
        memcpy(c->buffer + c->used, p, take);
        c->used += (uint32_t)take;
        p += take;
        len -= (CC_LONG)take;
        if (c->used < 64) return 1;
        sha_block(c->state, c->buffer);
        c->used = 0;
    }
    for (; len >= 64; p += 64, len -= 64) sha_block(c->state, p);
    memcpy(c->buffer, p, len);
    c->used = len;
    return 1;
}

int CC_SHA256_Final(unsigned char *md, CC_SHA256_CTX *c)
{
    uint64_t bits = c->length * 8;
    uint8_t pad = 0x80;
    CC_SHA256_Update(c, &pad, 1);
    uint8_t zero = 0;
    while (c->used != 56) CC_SHA256_Update(c, &zero, 1);
    uint8_t tail[8];
    for (int i = 0; i < 8; ++i) tail[i] = (uint8_t)(bits >> (56 - 8 * i));
    CC_SHA256_Update(c, tail, 8);
    for (int i = 0; i < 8; ++i) {
        md[4 * i] = (uint8_t)(c->state[i] >> 24);
        md[4 * i + 1] = (uint8_t)(c->state[i] >> 16);
        md[4 * i + 2] = (uint8_t)(c->state[i] >> 8);
        md[4 * i + 3] = (uint8_t)c->state[i];
    }
    memset(c, 0, sizeof *c);
    return 1;
}
