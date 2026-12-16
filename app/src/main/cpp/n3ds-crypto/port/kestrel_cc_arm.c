// SPDX-License-Identifier: GPL-3.0-or-later
// Kestrel Lab: AES-128 blocks on the ARMv8 AES instructions, for kestrel_cc.c, which calls these only when the processor
// has them (HWCAP_AES). Built with +crypto for this file alone. Round keys as kestrel_cc.c makes them: 11 x 16 bytes.
#if defined(__aarch64__)
#include <arm_neon.h>
#include <stddef.h>
#include <stdint.h>

int kestrel_cc_arm_ecb(int decrypt, const uint8_t *round_keys, const uint8_t *in, uint8_t *out, size_t blocks)
{
    uint8x16_t k[11];
    for (int r = 0; r < 11; ++r) k[r] = vld1q_u8(round_keys + 16 * r);
    if (!decrypt) {
        for (size_t b = 0; b < blocks; ++b) {
            uint8x16_t s = vld1q_u8(in + 16 * b);
            for (int r = 0; r < 9; ++r) s = vaesmcq_u8(vaeseq_u8(s, k[r]));
            s = veorq_u8(vaeseq_u8(s, k[9]), k[10]);
            vst1q_u8(out + 16 * b, s);
        }
    } else {
        for (size_t b = 0; b < blocks; ++b) {
            uint8x16_t s = vld1q_u8(in + 16 * b);
            for (int r = 0; r < 9; ++r) s = vaesimcq_u8(vaesdq_u8(s, k[r]));
            s = veorq_u8(vaesdq_u8(s, k[9]), k[10]);
            vst1q_u8(out + 16 * b, s);
        }
    }
    return 0;
}

int kestrel_cc_arm_cbc_decrypt(const uint8_t *round_keys, const uint8_t iv[16], const uint8_t *in, uint8_t *out, size_t blocks)
{
    uint8x16_t k[11];
    for (int r = 0; r < 11; ++r) k[r] = vld1q_u8(round_keys + 16 * r);
    uint8x16_t chain = vld1q_u8(iv);
    for (size_t b = 0; b < blocks; ++b) {
        uint8x16_t c = vld1q_u8(in + 16 * b); // read before writing: `in` may be `out`
        uint8x16_t s = c;
        for (int r = 0; r < 9; ++r) s = vaesimcq_u8(vaesdq_u8(s, k[r]));
        s = veorq_u8(vaesdq_u8(s, k[9]), k[10]);
        vst1q_u8(out + 16 * b, veorq_u8(s, chain));
        chain = c;
    }
    return 0;
}
#endif
