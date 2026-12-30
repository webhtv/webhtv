// Compare the AArch64 HEVC Main10 edge kernels with the pinned FFmpeg C code.
#include <stdint.h>
#include <stddef.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include "libavcodec/aarch64/h26x/dsp.h"

#define MAX_PB_SIZE 64
#define AV_INPUT_BUFFER_PADDING_SIZE 64
#define FUNC(name) reference_##name
#define av_clip_pixel(x) ((x) < 0 ? 0 : (x) > 1023 ? 1023 : (x))
typedef uint16_t pixel;
#include "sao_reference.h"

enum { SRC = 96, DST = 80, SIZE = 64 };
static pixel input[66 * SRC], expected[66 * DST], output[66 * DST];
static const uint8_t *src = (const uint8_t *)(input + SRC + 8);
static const int16_t offsets[][5] = {{0,31,11,-8,-31}, {0,0,0,0,0}, {0,3,17,-27,-1}};
typedef void (*filter)(uint8_t *, const uint8_t *, ptrdiff_t, const int16_t *, int, int, int);

static int verify(int pattern, int eo, int w, int h, const int16_t *offset) {
    filter neon = w <= 8 ? ff_hevc_sao_edge_filter_8x8_10_neon : ff_hevc_sao_edge_filter_16x16_10_neon;
    memset(expected, 0xff, sizeof(expected));
    memset(output, 0xff, sizeof(output));
    reference_sao_edge_filter((uint8_t *)(expected + DST), src, 2 * DST, offset, eo, w, h);
    neon((uint8_t *)(output + DST), src, 2 * DST, offset, eo, w, h);
    for (int y = -1; y <= h; y++) {
        for (int x = 0; x < DST; x++) {
            // FFmpeg reserves padding up to the next complete SIMD group.
            if (y >= 0 && y < h && x >= w && x < ((w + 7) & ~7)) continue;
            int i = (y + 1) * DST + x;
            if (expected[i] != output[i]) {
                fprintf(stderr, "Mismatch: pattern=%d eo=%d %dx%d (%d,%d) C=%u NEON=%u\n",
                        pattern, eo, w, h, x, y, expected[i], output[i]);
                return 1;
            }
        }
    }
    return 0;
}

static double time_ms(filter fn) {
    struct timespec start, end;
    clock_gettime(CLOCK_MONOTONIC, &start);
    for (int i = 0; i < 2048; ++i)
        fn((uint8_t *)output, src, 2 * DST, offsets[0], i % 4, SIZE, SIZE);
    clock_gettime(CLOCK_MONOTONIC, &end);
    return (end.tv_sec - start.tv_sec) * 1000.0 + (end.tv_nsec - start.tv_nsec) / 1e6;
}

int main(void) {
    unsigned state = 1, cases = 0;
    const int heights[] = {1, 2, 7, 8, 15, 16, 31, 48, 64};
    for (int pattern = 0; pattern < 3; ++pattern) {
        for (unsigned i = 0; i < sizeof(input) / sizeof(pixel); ++i) {
            state = 1664525 * state + 1013904223;
            input[i] = pattern == 0 ? 512 : pattern == 1 ? (i % 3 ? 1023 : 0) : state >> 22;
        }
        for (int eo = 0; eo < 4; ++eo)
            for (int w = 1; w <= SIZE; ++w)
                for (unsigned j = 0; j < sizeof(heights) / sizeof(int); ++j)
                    for (unsigned k = 0; k < sizeof(offsets) / sizeof(offsets[0]); ++k) {
                        if (verify(pattern, eo, w, heights[j], offsets[k])) return 1;
                        ++cases;
                    }
    }
    printf("PASS: %u HEVC Main10 SAO edge cases\n", cases);
    filter functions[] = {reference_sao_edge_filter, ff_hevc_sao_edge_filter_16x16_10_neon};
    for (int i = 0; i < 6; ++i) {
        double ms[2];
        ms[i % 2] = time_ms(functions[i % 2]);
        ms[1 - i % 2] = time_ms(functions[1 - i % 2]);
        printf("64x64 x 2048: C %.3f ms NEON %.3f ms\n", ms[0], ms[1]);
    }
    return 0;
}
