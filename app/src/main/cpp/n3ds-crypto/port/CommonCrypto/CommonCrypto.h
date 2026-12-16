// SPDX-License-Identifier: GPL-3.0-or-later
// Kestrel Lab: the few CommonCrypto calls n3ds-crypto makes (AES-128 CBC in one call, AES-128 ECB through a cryptor,
// SHA-256), for Android and Linux, so the library's sources build unchanged. Only what the library and its test use.
// The work is in kestrel_cc.c: the processor's AES instructions where it has them, plain C where it doesn't.
#ifndef KESTREL_COMMONCRYPTO_SHIM_H
#define KESTREL_COMMONCRYPTO_SHIM_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef int32_t CCCryptorStatus;
enum { kCCSuccess = 0, kCCParamError = -4300, kCCMemoryFailure = -4302, kCCUnimplemented = -4305 };
typedef uint32_t CCOperation;
enum { kCCEncrypt = 0, kCCDecrypt = 1 };
typedef uint32_t CCAlgorithm;
enum { kCCAlgorithmAES = 0 };
typedef uint32_t CCOptions;
enum { kCCOptionPKCS7Padding = 1, kCCOptionECBMode = 2 };

typedef struct kestrel_cc_cryptor *CCCryptorRef;

// AES-128 only, no padding: CBC (options 0, `iv` 16 bytes or NULL for zeros) or ECB (kCCOptionECBMode).
CCCryptorStatus CCCrypt(CCOperation op, CCAlgorithm alg, CCOptions options, const void *key, size_t keyLength,
                        const void *iv, const void *dataIn, size_t dataInLength, void *dataOut, size_t dataOutAvailable,
                        size_t *dataOutMoved);
// ECB only.
CCCryptorStatus CCCryptorCreate(CCOperation op, CCAlgorithm alg, CCOptions options, const void *key, size_t keyLength,
                                const void *iv, CCCryptorRef *cryptorRef);
CCCryptorStatus CCCryptorUpdate(CCCryptorRef cryptorRef, const void *dataIn, size_t dataInLength, void *dataOut,
                                size_t dataOutAvailable, size_t *dataOutMoved);
CCCryptorStatus CCCryptorRelease(CCCryptorRef cryptorRef);

typedef uint32_t CC_LONG;
typedef struct CC_SHA256state_st {
    uint32_t state[8];
    uint64_t length;
    uint8_t buffer[64];
    uint32_t used;
} CC_SHA256_CTX;

int CC_SHA256_Init(CC_SHA256_CTX *c);
int CC_SHA256_Update(CC_SHA256_CTX *c, const void *data, CC_LONG len);
int CC_SHA256_Final(unsigned char *md, CC_SHA256_CTX *c);

// Which AES is used: 1 for the processor's instructions, 0 for plain C (the self-test reports it).
int kestrel_cc_hardware_aes(void);

#ifdef __cplusplus
}
#endif

#endif
