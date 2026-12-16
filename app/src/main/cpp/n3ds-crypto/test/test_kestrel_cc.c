// SPDX-License-Identifier: GPL-3.0-or-later
// Kestrel Lab: published test vectors for the CommonCrypto stand-in (port/kestrel_cc.c): AES-128 from FIPS-197 C.1,
// AES-128-CBC from NIST SP 800-38A F.2.1/F.2.2, SHA-256 from FIPS 180-2 ("abc", the two-block message, a million
// "a"s). These are the standards' own example values, not 3DS keys. Run by tools/test-n3ds-crypto.sh.
#include "CommonCrypto/CommonCrypto.h"

#include <stdio.h>
#include <string.h>

static int failures;

static void hex(const char *text, uint8_t *out)
{
    for (size_t i = 0; text[2 * i]; ++i) sscanf(text + 2 * i, "%2hhx", &out[i]);
}

static void same(const char *what, const uint8_t *got, const char *want_hex, size_t length)
{
    uint8_t want[128];
    hex(want_hex, want);
    if (memcmp(got, want, length)) {
        printf("FAIL %s\n", what);
        failures++;
    } else {
        printf("ok   %s\n", what);
    }
}

int main(void)
{
    printf("AES on the processor's instructions: %s\n", kestrel_cc_hardware_aes() ? "yes" : "no");
    uint8_t key[16], plain[64], out[64], back[64], iv[16];
    size_t moved = 0;

    hex("000102030405060708090a0b0c0d0e0f", key);
    hex("00112233445566778899aabbccddeeff", plain);
    CCCrypt(kCCEncrypt, kCCAlgorithmAES, kCCOptionECBMode, key, 16, NULL, plain, 16, out, 16, &moved);
    same("AES-128 encrypt (FIPS-197)", out, "69c4e0d86a7b0430d8cdb78070b4c55a", 16);
    CCCrypt(kCCDecrypt, kCCAlgorithmAES, kCCOptionECBMode, key, 16, NULL, out, 16, back, 16, &moved);
    same("AES-128 decrypt (FIPS-197)", back, "00112233445566778899aabbccddeeff", 16);

    hex("2b7e151628aed2a6abf7158809cf4f3c", key);
    hex("000102030405060708090a0b0c0d0e0f", iv);
    hex("6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e5130c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710", plain);
    const char *cbc = "7649abac8119b246cee98e9b12e9197d5086cb9b507219ee95db113a917678b273bed6b8e3c1743b7116e69e222295163ff1caa1681fac09120eca307586e1a7";
    CCCrypt(kCCEncrypt, kCCAlgorithmAES, 0, key, 16, iv, plain, 64, out, 64, &moved);
    same("AES-128-CBC encrypt (SP 800-38A)", out, cbc, 64);
    CCCrypt(kCCDecrypt, kCCAlgorithmAES, 0, key, 16, iv, out, 64, back, 64, &moved);
    same("AES-128-CBC decrypt (SP 800-38A)", back, "6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e5130c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710", 64);
    memcpy(back, out, 64);
    CCCrypt(kCCDecrypt, kCCAlgorithmAES, 0, key, 16, iv, back, 64, back, 64, &moved);
    same("AES-128-CBC decrypt in place", back, "6bc1bee22e409f96e93d7e117393172aae2d8a571e03ac9c9eb76fac45af8e5130c81c46a35ce411e5fbc1191a0a52eff69f2445df4f9b17ad2b417be66c3710", 64);

    CCCryptorRef ref = NULL;
    hex("000102030405060708090a0b0c0d0e0f", key);
    hex("00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff", plain);
    CCCryptorCreate(kCCEncrypt, kCCAlgorithmAES, kCCOptionECBMode, key, 16, NULL, &ref);
    CCCryptorUpdate(ref, plain, 32, out, 64, &moved);
    CCCryptorRelease(ref);
    same("AES-128 cryptor, two blocks", out, "69c4e0d86a7b0430d8cdb78070b4c55a69c4e0d86a7b0430d8cdb78070b4c55a", 32);

    uint8_t md[32];
    CC_SHA256_CTX sha;
    CC_SHA256_Init(&sha);
    CC_SHA256_Update(&sha, "abc", 3);
    CC_SHA256_Final(md, &sha);
    same("SHA-256 abc", md, "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", 32);
    const char *two = "abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq";
    CC_SHA256_Init(&sha);
    CC_SHA256_Update(&sha, two, 20);
    CC_SHA256_Update(&sha, two + 20, (CC_LONG)strlen(two) - 20);
    CC_SHA256_Final(md, &sha);
    same("SHA-256 two blocks, in two pieces", md, "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", 32);
    static char million[1000000];
    memset(million, 'a', sizeof million);
    CC_SHA256_Init(&sha);
    CC_SHA256_Update(&sha, million, sizeof million);
    CC_SHA256_Final(md, &sha);
    same("SHA-256 a million a's", md, "cdc76e5c9914fb9281a1c7e284d73e67f1809a48a497200e046d39ccc7112cd0", 32);

    printf(failures ? "%d failed\n" : "all passed\n", failures);
    return failures != 0;
}
